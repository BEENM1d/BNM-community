#include <jni.h>

#include <atomic>
#include <algorithm>
#include <arpa/inet.h>
#include <cctype>
#include <cerrno>
#include <cstdint>
#include <cstdlib>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fstream>
#include <sstream>
#include <string>
#include <unordered_set>
#include <sys/prctl.h>
#include <sys/system_properties.h>
#include <sys/socket.h>
#include <sys/mman.h>
#include <unistd.h>
#include <vector>

namespace {

constexpr const char* kBridgeClass = "com/beenm/bnm/security/oO0OooO0";
constexpr const char* kSentinelBridgeClass = "com/beenm/bnm/security/Oo0oO0o0";
constexpr int kCodeDebugger = 1002;
constexpr int kCodeHookArtifact = 1004;
constexpr int kCodeRoot = 1006;
constexpr int kCodeSignature = 1007;
constexpr int kCodeIntegrity = 1009;
constexpr const char* kGuardSoName = "libo0Ooo0O0.so";
constexpr const char* kSentinelSoName = "libOoO0o00o.so";
constexpr const char* kAllowedFrameworkSo = "libandroidx.graphics.path.so";
constexpr const char* kExpectedPackageNameObf = "39353774383f3f343774383437";
constexpr const char* kExpectedAppClassObf = "39353774383f3f343774383437741834371b2a2a";
constexpr int kObfKey = 0x5A;
constexpr size_t kIntegrityFunctionProbeSize = 64;
constexpr uint64_t kProbeSecret = 0x9e3779b97f4a7c15ull;
constexpr uint32_t kZipCentralDirHeaderSig = 0x02014b50u;
constexpr uint32_t kZipEocdSig = 0x06054b50u;
constexpr size_t kZipEocdMinSize = 22;
constexpr size_t kZipEocdMaxScan = kZipEocdMinSize + 0xFFFFu;
constexpr size_t kDecoyPagesPerRegion = 16;

jstring NativeDetectRisk(JNIEnv* env, jobject thiz, jstring apkPathJ);
void NativeCrashNow(JNIEnv* env, jobject thiz, jint code);
jlong NativeProbe(JNIEnv* env, jobject thiz, jlong seed);
jstring NativeIssueCapability(JNIEnv* env, jobject thiz, jstring apkPathJ, jlong nonceJ, jstring peerTokenJ);
jstring NativeDescribeSelf(JNIEnv* env, jobject thiz);

std::vector<uint8_t> gBaselineNativeDetectRisk;
std::vector<uint8_t> gBaselineNativeCrashNow;
std::vector<uint8_t> gBaselineNativeProbe;
std::atomic<int> gRwxConsecutiveHits{0};
void* gTrapPage = nullptr;
size_t gTrapPageSize = 0;
bool gTrapPageActive = false;
size_t gDecoyPageSize = 0;
constexpr int kRwxStrikeThreshold = 3;

struct DecoyRegion {
    void* addr = nullptr;
    size_t size = 0;
    int prot = 0;
    const char* tag = nullptr;
    bool active = false;
};

DecoyRegion gDecoyRegionA;
DecoyRegion gDecoyRegionCa;
DecoyRegion gDecoyRegionCb;

std::string Trim(const std::string& text);
std::string JStringToStd(JNIEnv* env, jstring text);

std::string PackRisk(int code, const std::string& detail) {
    std::ostringstream out;
    out << "c" << code << ":" << detail;
    return out.str();
}

std::string Hash64HexText(const std::string& text) {
    uint64_t hash = 14695981039346656037ull;
    constexpr uint64_t prime = 1099511628211ull;
    for (unsigned char c : text) {
        hash ^= static_cast<uint64_t>(c);
        hash *= prime;
    }
    std::ostringstream out;
    out << std::hex << std::nouppercase << hash;
    return out.str();
}

bool StartsWith(const std::string& text, const std::string& prefix) {
    return text.size() >= prefix.size() && text.compare(0, prefix.size(), prefix) == 0;
}

bool EndsWith(const std::string& text, const std::string& suffix) {
    return text.size() >= suffix.size() &&
        text.compare(text.size() - suffix.size(), suffix.size(), suffix) == 0;
}

std::vector<std::string> SplitByChar(const std::string& text, char delimiter) {
    std::vector<std::string> out;
    std::string current;
    current.reserve(text.size());
    for (char c : text) {
        if (c == delimiter) {
            out.push_back(current);
            current.clear();
        } else {
            current.push_back(c);
        }
    }
    out.push_back(current);
    return out;
}

std::string ToLower(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return value;
}

bool EqualsIgnoreCase(const std::string& a, const std::string& b) {
    return ToLower(a) == ToLower(b);
}

bool IsDexEntryName(const std::string& lowerName) {
    if (!StartsWith(lowerName, "classes") || !EndsWith(lowerName, ".dex")) return false;
    if (lowerName == "classes.dex") return true;
    const std::string mid = lowerName.substr(7, lowerName.size() - 11);
    if (mid.empty()) return false;
    return std::all_of(mid.begin(), mid.end(), [](unsigned char c) { return std::isdigit(c) != 0; });
}

bool FileExists(const std::string& path) {
    std::ifstream file(path, std::ios::in | std::ios::binary);
    return file.good();
}

struct ApkZipMeta {
    uint64_t fileSize = 0;
    uint64_t eocdOffset = 0;
    uint64_t centralDirOffset = 0;
    uint64_t centralDirSize = 0;
    uint16_t centralDirEntries = 0;
};

struct MapsEntry {
    uintptr_t start = 0;
    uintptr_t end = 0;
    std::string perms;
    uint64_t offset = 0;
    std::string path;
};

bool ParseMapsEntry(const std::string& line, MapsEntry* out) {
    if (out == nullptr) return false;
    std::istringstream iss(line);
    std::string range;
    std::string perms;
    std::string offsetHex;
    std::string dev;
    std::string inode;
    if (!(iss >> range >> perms >> offsetHex >> dev >> inode)) return false;

    const auto dash = range.find('-');
    if (dash == std::string::npos) return false;
    const std::string startHex = range.substr(0, dash);
    const std::string endHex = range.substr(dash + 1);
    const uintptr_t start = static_cast<uintptr_t>(std::strtoull(startHex.c_str(), nullptr, 16));
    const uintptr_t end = static_cast<uintptr_t>(std::strtoull(endHex.c_str(), nullptr, 16));
    if (start == 0 || end <= start) return false;

    std::string rest;
    std::getline(iss, rest);
    out->start = start;
    out->end = end;
    out->perms = perms;
    out->offset = static_cast<uint64_t>(std::strtoull(offsetHex.c_str(), nullptr, 16));
    out->path = Trim(rest);
    return true;
}

std::vector<MapsEntry> ReadSelfMapsEntries() {
    std::vector<MapsEntry> out;
    std::ifstream file("/proc/self/maps");
    if (!file.is_open()) return out;
    std::string line;
    while (std::getline(file, line)) {
        MapsEntry entry;
        if (ParseMapsEntry(line, &entry)) {
            out.push_back(entry);
        }
    }
    return out;
}

bool IsExecPerm(const std::string& perms) {
    return perms.size() >= 3 && perms[2] == 'x';
}

bool IsRwxPerm(const std::string& perms) {
    return perms.size() >= 3 && perms[0] == 'r' && perms[1] == 'w' && perms[2] == 'x';
}

bool IsNoAccessPerm(const std::string& perms) {
    return perms.size() >= 3 && perms[0] == '-' && perms[1] == '-' && perms[2] == '-';
}

bool IsDecoyProtSatisfied(const std::string& perms, int prot) {
    if (perms.size() < 3) return false;
    if ((prot & PROT_READ) != 0 && perms[0] != 'r') return false;
    if ((prot & PROT_WRITE) != 0 && perms[1] != 'w') return false;
    if ((prot & PROT_EXEC) != 0 && perms[2] != 'x') return false;
    return true;
}

void InitTrapPage() {
    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return;
    void* page = mmap(
        nullptr,
        static_cast<size_t>(pageSize),
        PROT_NONE,
        MAP_PRIVATE | MAP_ANONYMOUS,
        -1,
        0
    );
    if (page == MAP_FAILED || page == nullptr) return;
    gTrapPage = page;
    gTrapPageSize = static_cast<size_t>(pageSize);
    gTrapPageActive = true;
}

bool VerifyTrapPageIntegrity() {
    if (!gTrapPageActive || gTrapPage == nullptr || gTrapPageSize == 0) return true;
    const uintptr_t trapStart = reinterpret_cast<uintptr_t>(gTrapPage);
    const uintptr_t trapEnd = trapStart + gTrapPageSize;
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (entry.start > trapStart) continue;
        if (entry.end < trapEnd) continue;
        return IsNoAccessPerm(entry.perms);
    }
    return false;
}

void InitOneDecoyRegion(DecoyRegion* out, int prot, const char* tag) {
    if (out == nullptr || gDecoyPageSize == 0) return;
    const size_t size = gDecoyPageSize * kDecoyPagesPerRegion;
    void* page = mmap(
        nullptr,
        size,
        prot,
        MAP_PRIVATE | MAP_ANONYMOUS,
        -1,
        0
    );
    if (page == MAP_FAILED || page == nullptr) return;
    out->addr = page;
    out->size = size;
    out->prot = prot;
    out->tag = tag;
    out->active = true;
#ifdef MADV_DONTDUMP
    (void)madvise(page, size, MADV_DONTDUMP);
#endif
}

void InitDecoyRegions() {
    if (gDecoyPageSize != 0) return;
    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return;
    gDecoyPageSize = static_cast<size_t>(pageSize);

    // Decoy regions aligned with common scanner range presets (A / Ca / Cb style buckets).
    InitOneDecoyRegion(&gDecoyRegionA, PROT_READ | PROT_WRITE, "bnm_a");
    InitOneDecoyRegion(&gDecoyRegionCa, PROT_READ, "bnm_ca");
    InitOneDecoyRegion(&gDecoyRegionCb, PROT_READ | PROT_WRITE, "bnm_cb");
}

bool IsDecoyRegionTouched(const DecoyRegion& region) {
    if (!region.active || region.addr == nullptr || region.size == 0 || gDecoyPageSize == 0) return false;
    const size_t pageCount = region.size / gDecoyPageSize;
    if (pageCount == 0) return false;
    std::vector<unsigned char> vec(pageCount, 0);
    if (mincore(region.addr, region.size, vec.data()) != 0) return false;
    for (unsigned char b : vec) {
        if ((b & 0x01u) != 0u) return true;
    }
    return false;
}

bool IsDecoyRegionPermCompromised(const DecoyRegion& region) {
    if (!region.active || region.addr == nullptr || region.size == 0) return false;
    const uintptr_t start = reinterpret_cast<uintptr_t>(region.addr);
    const uintptr_t end = start + region.size;
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (entry.start > start) continue;
        if (entry.end < end) continue;
        return !IsDecoyProtSatisfied(entry.perms, region.prot);
    }
    return true;
}

bool VerifyDecoyRegionsIntegrity() {
    const DecoyRegion regions[] = {gDecoyRegionA, gDecoyRegionCa, gDecoyRegionCb};
    for (const auto& region : regions) {
        if (!region.active) continue;
        if (IsDecoyRegionPermCompromised(region)) return false;
        if (IsDecoyRegionTouched(region)) return false;
    }
    return true;
}

bool HasRwxMemoryPage() {
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (IsRwxPerm(entry.perms)) return true;
    }
    return false;
}

bool CompareMappedRegionWithFile(const MapsEntry& entry) {
    if (!IsExecPerm(entry.perms)) return true;
    if (entry.path.empty() || entry.path[0] != '/') return true;
    if (entry.path.find("!/") != std::string::npos) return true;
    if (!FileExists(entry.path)) return true;

    const size_t size = static_cast<size_t>(entry.end - entry.start);
    if (size == 0 || size > (32u * 1024u * 1024u)) return true;

    std::ifstream file(entry.path, std::ios::binary);
    if (!file.is_open()) return true;
    file.seekg(static_cast<std::streamoff>(entry.offset), std::ios::beg);
    if (!file.good()) return true;

    std::vector<uint8_t> disk(size);
    file.read(reinterpret_cast<char*>(disk.data()), static_cast<std::streamsize>(size));
    if (file.gcount() != static_cast<std::streamsize>(size)) return true;

    const auto* mem = reinterpret_cast<const uint8_t*>(entry.start);
    return std::memcmp(mem, disk.data(), size) == 0;
}

bool VerifyCoreSoMemoryIntegrity() {
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (!IsExecPerm(entry.perms)) continue;
        const std::string lowerPath = ToLower(entry.path);
        const bool isGuard = lowerPath.find(ToLower(kGuardSoName)) != std::string::npos;
        const bool isSentinel = lowerPath.find(ToLower(kSentinelSoName)) != std::string::npos;
        if (!isGuard && !isSentinel) continue;
        if (entry.path.find("!/") != std::string::npos) continue;
        if (!FileExists(entry.path)) continue;
        if (!CompareMappedRegionWithFile(entry)) return false;
    }
    return true;
}

std::vector<uint8_t> SnapshotFunctionBytes(const void* fn, size_t size) {
    std::vector<uint8_t> out;
    if (fn == nullptr || size == 0) return out;
    out.resize(size);
    std::memcpy(out.data(), fn, size);
    return out;
}

bool IsFunctionPatched(const void* fn, const std::vector<uint8_t>& baseline) {
    if (fn == nullptr || baseline.empty()) return false;
    const auto current = SnapshotFunctionBytes(fn, baseline.size());
    return current != baseline;
}

bool HasInlineFunctionPatch() {
    if (IsFunctionPatched(reinterpret_cast<const void*>(NativeDetectRisk), gBaselineNativeDetectRisk)) return true;
    if (IsFunctionPatched(reinterpret_cast<const void*>(NativeCrashNow), gBaselineNativeCrashNow)) return true;
    if (IsFunctionPatched(reinterpret_cast<const void*>(NativeProbe), gBaselineNativeProbe)) return true;
    return false;
}

bool FunctionBelongsToExpectedLibrary(const void* fn, const std::string& expectedSoName) {
    if (fn == nullptr) return false;
    Dl_info info {};
    if (dladdr(fn, &info) == 0 || info.dli_fname == nullptr || info.dli_fbase == nullptr) return false;
    const std::string lowerPath = ToLower(info.dli_fname);
    const std::string lowerSo = ToLower(expectedSoName);
    if (lowerPath.find(lowerSo) == std::string::npos) return false;
    const uintptr_t fnAddr = reinterpret_cast<uintptr_t>(fn);
    const uintptr_t baseAddr = reinterpret_cast<uintptr_t>(info.dli_fbase);
    if (fnAddr < baseAddr) return false;
    if ((fnAddr - baseAddr) > (64u * 1024u * 1024u)) return false;
    return true;
}

bool HasFunctionOriginMismatch() {
    if (!FunctionBelongsToExpectedLibrary(reinterpret_cast<const void*>(NativeDetectRisk), kGuardSoName)) return true;
    if (!FunctionBelongsToExpectedLibrary(reinterpret_cast<const void*>(NativeCrashNow), kGuardSoName)) return true;
    if (!FunctionBelongsToExpectedLibrary(reinterpret_cast<const void*>(NativeProbe), kGuardSoName)) return true;
    return false;
}

bool HasUnexpectedExecutableAnonymousMap() {
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (!IsExecPerm(entry.perms)) continue;
        if (!entry.path.empty()) continue;
        return true;
    }
    return false;
}

bool IsLikelyPackageName(const std::string& candidate) {
    if (candidate.size() < 3) return false;
    if (candidate.find('.') == std::string::npos) return false;
    if (candidate.front() == '.' || candidate.back() == '.') return false;
    return std::all_of(candidate.begin(), candidate.end(), [](unsigned char c) {
        return std::isalnum(c) != 0 || c == '.' || c == '_';
    });
}

std::string ExtractPackageNameFromApkPath(const std::string& apkPath) {
    if (apkPath.empty()) return "";
    const auto tokens = SplitByChar(apkPath, '/');
    for (const auto& token : tokens) {
        if (token.empty() || token == "data" || token == "app" || token == "base.apk") continue;
        const auto dashPos = token.find('-');
        if (dashPos != std::string::npos) {
            const std::string maybe = token.substr(0, dashPos);
            if (IsLikelyPackageName(maybe)) return maybe;
        }
        if (IsLikelyPackageName(token)) return token;
    }
    return "";
}

bool HasUnexpectedAppSoInMaps(const std::string& packageName) {
    if (packageName.empty()) return false;
    std::ifstream file("/proc/self/maps");
    if (!file.is_open()) return false;

    const std::string userRoot = "/data/user/0/" + packageName + "/";
    const std::string userDeRoot = "/data/user_de/0/" + packageName + "/";
    std::string line;
    while (std::getline(file, line)) {
        if (line.find(".so") == std::string::npos) continue;
        if (line.find(" r-xp ") == std::string::npos && line.find(" r--p ") == std::string::npos) continue;

        const bool inWritableAppPath =
            line.find(userRoot) != std::string::npos ||
            line.find(userDeRoot) != std::string::npos;
        if (!inWritableAppPath) continue;

        const std::string lower = ToLower(line);
        const bool allowed =
            lower.find(ToLower(kGuardSoName)) != std::string::npos ||
            lower.find(ToLower(kSentinelSoName)) != std::string::npos ||
            lower.find(ToLower(kAllowedFrameworkSo)) != std::string::npos;
        if (!allowed) return true;
    }
    return false;
}

uint16_t ReadLe16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) |
        (static_cast<uint16_t>(p[1]) << 8);
}

uint32_t ReadLe32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
        (static_cast<uint32_t>(p[1]) << 8) |
        (static_cast<uint32_t>(p[2]) << 16) |
        (static_cast<uint32_t>(p[3]) << 24);
}

bool ReadFileRange(std::ifstream* file, uint64_t offset, uint8_t* out, size_t size) {
    if (file == nullptr || out == nullptr) return false;
    file->clear();
    file->seekg(static_cast<std::streamoff>(offset), std::ios::beg);
    if (!file->good()) return false;
    file->read(reinterpret_cast<char*>(out), static_cast<std::streamsize>(size));
    return file->gcount() == static_cast<std::streamsize>(size);
}

bool FindZipEocd(const std::string& apkPath, ApkZipMeta* outMeta) {
    if (outMeta == nullptr) return false;
    std::ifstream file(apkPath, std::ios::binary);
    if (!file.is_open()) return false;

    file.seekg(0, std::ios::end);
    const auto endPos = file.tellg();
    if (endPos <= 0) return false;
    const uint64_t fileSize = static_cast<uint64_t>(endPos);
    if (fileSize < kZipEocdMinSize) return false;

    const size_t tailSize = static_cast<size_t>(std::min<uint64_t>(fileSize, kZipEocdMaxScan));
    std::vector<uint8_t> tail(tailSize);
    if (!ReadFileRange(&file, fileSize - tailSize, tail.data(), tail.size())) return false;

    for (size_t i = tailSize - kZipEocdMinSize + 1; i-- > 0;) {
        const uint8_t* p = tail.data() + i;
        if (ReadLe32(p) != kZipEocdSig) continue;
        const uint16_t commentLen = ReadLe16(p + 20);
        if (i + kZipEocdMinSize + commentLen != tailSize) continue;

        const uint16_t diskNo = ReadLe16(p + 4);
        const uint16_t centralDiskNo = ReadLe16(p + 6);
        const uint16_t entriesOnDisk = ReadLe16(p + 8);
        const uint16_t entriesTotal = ReadLe16(p + 10);
        const uint32_t centralSize32 = ReadLe32(p + 12);
        const uint32_t centralOffset32 = ReadLe32(p + 16);
        if (diskNo != 0 || centralDiskNo != 0) return false;
        if (entriesOnDisk != entriesTotal) return false;
        if (centralSize32 == 0xFFFFFFFFu || centralOffset32 == 0xFFFFFFFFu) return false;

        const uint64_t eocdOffset = (fileSize - tailSize) + i;
        const uint64_t centralSize = static_cast<uint64_t>(centralSize32);
        const uint64_t centralOffset = static_cast<uint64_t>(centralOffset32);
        if (centralOffset + centralSize != eocdOffset) return false;

        outMeta->fileSize = fileSize;
        outMeta->eocdOffset = eocdOffset;
        outMeta->centralDirOffset = centralOffset;
        outMeta->centralDirSize = centralSize;
        outMeta->centralDirEntries = entriesTotal;
        return true;
    }
    return false;
}

bool ReadZipEntryNames(const std::string& apkPath, std::vector<std::string>* outNames) {
    if (outNames == nullptr) return false;

    ApkZipMeta meta;
    if (!FindZipEocd(apkPath, &meta)) return false;
    if (meta.centralDirOffset + meta.centralDirSize > meta.fileSize) return false;

    std::ifstream file(apkPath, std::ios::binary);
    if (!file.is_open()) return false;
    std::vector<uint8_t> central(static_cast<size_t>(meta.centralDirSize));
    if (!central.empty() && !ReadFileRange(&file, meta.centralDirOffset, central.data(), central.size())) {
        return false;
    }

    size_t offset = 0;
    std::unordered_set<std::string> dedupe;
    dedupe.reserve(static_cast<size_t>(meta.centralDirEntries) + 8u);

    while (offset + 46u <= central.size()) {
        const uint8_t* header = central.data() + offset;
        if (ReadLe32(header) != kZipCentralDirHeaderSig) return false;
        const uint16_t nameLen = ReadLe16(header + 28);
        const uint16_t extraLen = ReadLe16(header + 30);
        const uint16_t commentLen = ReadLe16(header + 32);
        const size_t fullLen = 46u + static_cast<size_t>(nameLen) + extraLen + commentLen;
        if (offset + fullLen > central.size()) return false;
        const std::string name(
            reinterpret_cast<const char*>(header + 46),
            reinterpret_cast<const char*>(header + 46 + nameLen)
        );
        if (dedupe.insert(name).second) {
            outNames->push_back(name);
        }
        offset += fullLen;
    }

    if (offset != central.size()) return false;
    std::sort(outNames->begin(), outNames->end());
    return true;
}

std::string Trim(const std::string& text) {
    const auto begin = text.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) return "";
    const auto end = text.find_last_not_of(" \t\r\n");
    return text.substr(begin, end - begin + 1);
}

std::string JStringToStd(JNIEnv* env, jstring text) {
    if (env == nullptr || text == nullptr) return "";
    const char* raw = env->GetStringUTFChars(text, nullptr);
    if (raw == nullptr) return "";
    std::string out(raw);
    env->ReleaseStringUTFChars(text, raw);
    return out;
}

int HexValue(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

std::string DecodeXorHex(const std::string& text, int key) {
    if ((text.size() % 2) != 0) return "";
    std::string out;
    out.reserve(text.size() / 2);
    for (size_t i = 0; i < text.size(); i += 2) {
        const int hi = HexValue(text[i]);
        const int lo = HexValue(text[i + 1]);
        if (hi < 0 || lo < 0) return "";
        const auto b = static_cast<unsigned char>((hi << 4) | lo);
        out.push_back(static_cast<char>(b ^ key));
    }
    return out;
}

std::string DecodeExpectedPackageName() {
    return Trim(DecodeXorHex(kExpectedPackageNameObf, kObfKey));
}

std::string DecodeExpectedAppClassName() {
    return Trim(DecodeXorHex(kExpectedAppClassObf, kObfKey));
}

jobject GetCurrentApplicationObj(JNIEnv* env) {
    if (env == nullptr) return nullptr;
    jclass activityThreadClass = env->FindClass("android/app/ActivityThread");
    if (activityThreadClass == nullptr) return nullptr;
    jmethodID midCurrentApplication = env->GetStaticMethodID(
        activityThreadClass,
        "currentApplication",
        "()Landroid/app/Application;"
    );
    if (midCurrentApplication == nullptr) return nullptr;
    jobject appObj = env->CallStaticObjectMethod(activityThreadClass, midCurrentApplication);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return appObj;
}

std::string GetSourceApkPath(JNIEnv* env, jobject context) {
    if (env == nullptr || context == nullptr) return "";
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return "";
    jmethodID midGetApplicationInfo = env->GetMethodID(
        contextClass,
        "getApplicationInfo",
        "()Landroid/content/pm/ApplicationInfo;"
    );
    if (midGetApplicationInfo == nullptr) return "";
    jobject appInfoObj = env->CallObjectMethod(context, midGetApplicationInfo);
    if (env->ExceptionCheck() || appInfoObj == nullptr) {
        env->ExceptionClear();
        return "";
    }
    jclass appInfoClass = env->GetObjectClass(appInfoObj);
    if (appInfoClass == nullptr) return "";
    jfieldID fidSourceDir = env->GetFieldID(appInfoClass, "sourceDir", "Ljava/lang/String;");
    if (fidSourceDir == nullptr) return "";
    auto* sourceDirJ = reinterpret_cast<jstring>(env->GetObjectField(appInfoObj, fidSourceDir));
    return JStringToStd(env, sourceDirJ);
}

std::string QuerySentinelStartupRisk(JNIEnv* env) {
    if (env == nullptr) return "";
    jobject appObj = GetCurrentApplicationObj(env);
    if (appObj == nullptr) {
        // Too early in process startup, defer strict check to subsequent calls.
        return "";
    }

    const std::string apkPath = GetSourceApkPath(env, appObj);
    if (apkPath.empty()) return "";

    jclass sentinelBridgeClass = env->FindClass(kSentinelBridgeClass);
    if (sentinelBridgeClass == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return "";
    }

    jstring apkPathJ = env->NewStringUTF(apkPath.c_str());
    if (apkPathJ == nullptr) {
        return "";
    }

    std::string wrapperRisk;
    bool wrapperCalled = false;
    // Preferred path: Kotlin wrapper.
    jmethodID midDetectStartupRisk = env->GetStaticMethodID(
        sentinelBridgeClass,
        "detectStartupRisk",
        "(Landroid/content/Context;Ljava/lang/String;ZZ)Ljava/lang/String;"
    );
    if (midDetectStartupRisk != nullptr) {
        wrapperCalled = true;
        auto* riskJ = reinterpret_cast<jstring>(
            env->CallStaticObjectMethod(
                sentinelBridgeClass,
                midDetectStartupRisk,
                appObj,
                apkPathJ,
                JNI_FALSE,
                JNI_FALSE
            )
        );
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        } else {
            wrapperRisk = JStringToStd(env, riskJ);
        }
    } else if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }

    // Direct path: call private native bridge method directly.
    jfieldID fidInstance = env->GetStaticFieldID(
        sentinelBridgeClass,
        "INSTANCE",
        "Lcom/beenm/bnm/security/Oo0oO0o0;"
    );
    if (fidInstance == nullptr) {
        env->ExceptionClear();
        return wrapperRisk;
    }
    jobject sentinelObj = env->GetStaticObjectField(sentinelBridgeClass, fidInstance);
    if (env->ExceptionCheck() || sentinelObj == nullptr) {
        env->ExceptionClear();
        return wrapperRisk;
    }

    jmethodID midNativeStartup = env->GetMethodID(
        sentinelBridgeClass,
        "u",
        "(Landroid/content/Context;Ljava/lang/String;ZZ)Ljava/lang/String;"
    );
    if (midNativeStartup == nullptr) {
        env->ExceptionClear();
        return wrapperRisk;
    }

    auto* riskJ = reinterpret_cast<jstring>(
        env->CallObjectMethod(
            sentinelObj,
            midNativeStartup,
            appObj,
            apkPathJ,
            JNI_FALSE,
            JNI_FALSE
        )
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return wrapperRisk;
    }
    const std::string nativeRisk = JStringToStd(env, riskJ);
    if (wrapperCalled && wrapperRisk != nativeRisk) {
        return PackRisk(kCodeHookArtifact, "native:sentinel-bridge-mismatch");
    }
    return nativeRisk;
}

std::string GetContextPackageName(JNIEnv* env, jobject context) {
    if (env == nullptr || context == nullptr) return "";
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return "";
    jmethodID midGetPackageName = env->GetMethodID(contextClass, "getPackageName", "()Ljava/lang/String;");
    if (midGetPackageName == nullptr) return "";
    auto* pkgNameJ = reinterpret_cast<jstring>(env->CallObjectMethod(context, midGetPackageName));
    if (env->ExceptionCheck() || pkgNameJ == nullptr) {
        env->ExceptionClear();
        return "";
    }
    return JStringToStd(env, pkgNameJ);
}

std::string GetRuntimeAppClassName(JNIEnv* env, jobject context) {
    if (env == nullptr || context == nullptr) return "";
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return "";
    jmethodID midGetApplicationInfo = env->GetMethodID(
        contextClass,
        "getApplicationInfo",
        "()Landroid/content/pm/ApplicationInfo;"
    );
    if (midGetApplicationInfo == nullptr) return "";
    jobject appInfoObj = env->CallObjectMethod(context, midGetApplicationInfo);
    if (env->ExceptionCheck() || appInfoObj == nullptr) {
        env->ExceptionClear();
        return "";
    }
    jclass appInfoClass = env->GetObjectClass(appInfoObj);
    if (appInfoClass == nullptr) return "";
    jfieldID fidClassName = env->GetFieldID(appInfoClass, "className", "Ljava/lang/String;");
    if (fidClassName == nullptr) return "";
    auto* classNameJ = reinterpret_cast<jstring>(env->GetObjectField(appInfoObj, fidClassName));
    return JStringToStd(env, classNameJ);
}

std::string DetectRuntimeIdentityRisk(JNIEnv* env) {
    jobject appObj = GetCurrentApplicationObj(env);
    if (appObj == nullptr) return "";

    const std::string expectedPackageName = DecodeExpectedPackageName();
    const std::string expectedAppClassName = DecodeExpectedAppClassName();
    if (expectedPackageName.empty() || expectedAppClassName.empty()) {
        return PackRisk(kCodeSignature, "native:sig-expected-empty");
    }

    const std::string runtimePackageName = GetContextPackageName(env, appObj);
    if (runtimePackageName.empty()) {
        return PackRisk(kCodeSignature, "native:sig-runtime-package-empty");
    }
    if (!EqualsIgnoreCase(runtimePackageName, expectedPackageName)) {
        return PackRisk(kCodeSignature, "native:sig-runtime-package-mismatch");
    }

    const std::string runtimeAppClassName = GetRuntimeAppClassName(env, appObj);
    if (runtimeAppClassName.empty()) {
        return PackRisk(kCodeSignature, "native:sig-runtime-app-class-empty");
    }
    if (!EqualsIgnoreCase(runtimeAppClassName, expectedAppClassName)) {
        return PackRisk(kCodeSignature, "native:sig-runtime-app-class-mismatch");
    }

    return "";
}

std::string AuditApkRuntimeTopology(JNIEnv* env, const std::string& apkPath) {
    (void)env;
    if (apkPath.empty()) return PackRisk(kCodeIntegrity, "native:apk-path-empty");
    std::vector<std::string> entries;
    if (!ReadZipEntryNames(apkPath, &entries)) {
        return PackRisk(kCodeIntegrity, "native:apk-zip-parse-failed");
    }

    int dexCount = 0;
    bool hasMainSo = false;
    bool hasSentinelSo = false;
    bool extraSo = false;
    bool unknownEntry = false;
    bool unknownAssetEntry = false;

    for (const auto& name : entries) {
        const std::string lower = ToLower(name);
        const bool isDirectory = !lower.empty() && lower.back() == '/';

        if (IsDexEntryName(lower)) {
            ++dexCount;
        }

        if (StartsWith(lower, "lib/") && EndsWith(lower, ".so")) {
            const auto slash = lower.find_last_of('/');
            const std::string soName = slash == std::string::npos ? lower : lower.substr(slash + 1);
            if (soName == ToLower(kGuardSoName)) {
                hasMainSo = true;
            } else if (soName == ToLower(kSentinelSoName)) {
                hasSentinelSo = true;
            } else if (soName == ToLower(kAllowedFrameworkSo)) {
                // allowed
            } else {
                extraSo = true;
            }
        }

        const bool isKnownTopLevelFile = (
            lower == "androidmanifest.xml" ||
            lower == "classes.dex" ||
            lower == "resources.arsc" ||
            lower == "debugprobeskt.bin" ||
            lower == "kotlin-tooling-metadata.json"
        );
        const bool isKnownPrefix = (
            StartsWith(lower, "lib/") ||
            StartsWith(lower, "res/") ||
            StartsWith(lower, "meta-inf/") ||
            StartsWith(lower, "assets/") ||
            StartsWith(lower, "kotlin/")
        );
        if (!isDirectory && !isKnownTopLevelFile && !isKnownPrefix) {
            unknownEntry = true;
        }

        if (!isDirectory && StartsWith(lower, "assets/")) {
            const bool isKnownAsset =
                lower == "assets/command_library_default.json" ||
                lower == "assets/dexopt/baseline.prof" ||
                lower == "assets/dexopt/baseline.profm" ||
                lower == "assets/payload/core.bin";
            if (!isKnownAsset) {
                unknownAssetEntry = true;
            }
        }
    }

    if (unknownEntry) return PackRisk(kCodeHookArtifact, "native:apk-unknown-entry");
    if (unknownAssetEntry) return PackRisk(kCodeHookArtifact, "native:apk-unknown-asset");
    if (dexCount != 1) return PackRisk(kCodeSignature, "native:apk-dex-topology-mismatch");
    if (extraSo) return PackRisk(kCodeSignature, "native:apk-so-topology-mismatch");
    if (!hasMainSo || !hasSentinelSo) return PackRisk(kCodeIntegrity, "native:apk-core-so-missing");
    return "";
}

std::string GetSystemProperty(const char* key) {
    char value[PROP_VALUE_MAX];
    const int len = __system_property_get(key, value);
    if (len <= 0) return "";
    return std::string(value, static_cast<size_t>(len));
}

int ReadTracerPid() {
    std::ifstream file("/proc/self/status");
    if (!file.is_open()) return -1;
    std::string line;
    while (std::getline(file, line)) {
        if (line.rfind("TracerPid:", 0) == 0) {
            std::string value = line.substr(10);
            return std::atoi(value.c_str());
        }
    }
    return -1;
}

int ReadStatusIntField(const std::string& key, int fallback) {
    std::ifstream file("/proc/self/status");
    if (!file.is_open()) return fallback;
    std::string line;
    while (std::getline(file, line)) {
        if (line.rfind(key, 0) == 0) {
            return std::atoi(line.substr(key.size()).c_str());
        }
    }
    return fallback;
}

bool IsSelfDumpableDisabled() {
    const int dumpable = ReadStatusIntField("Dumpable:", -1);
    if (dumpable < 0) return true;
    return dumpable == 0;
}

bool IsNoNewPrivsEnabled() {
    const int value = ReadStatusIntField("NoNewPrivs:", -1);
    if (value < 0) return true;
    return value == 1;
}

bool TextContainsHookToken(const std::string& text) {
    static const std::vector<std::string> kKeys = {
        "frida", "xposed", "substrate", "edxp", "lsposed", "zygisk", "magisk", "sandhook", "signaturekiller"
    };
    for (const auto& key : kKeys) {
        if (text.find(key) != std::string::npos) return true;
    }
    return false;
}

bool MapsContainsSuspiciousToken() {
    std::ifstream file("/proc/self/maps");
    if (!file.is_open()) return false;
    std::string line;
    while (std::getline(file, line)) {
        if (TextContainsHookToken(ToLower(line))) return true;
    }
    return false;
}

bool ThreadNameContainsHookToken() {
    // Inspect task thread names to detect frida/gum/js loops.
    std::ifstream taskList("/proc/self/task");
    (void)taskList;
    for (int tid = 1; tid <= 32768; ++tid) {
        std::ostringstream path;
        path << "/proc/self/task/" << tid << "/comm";
        std::ifstream file(path.str());
        if (!file.is_open()) continue;
        std::string line;
        if (!std::getline(file, line)) continue;
        if (TextContainsHookToken(ToLower(line))) return true;
    }
    return false;
}

bool HasRootBinaryArtifact() {
    const std::vector<std::string> paths = {
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/bin/.ext/.su",
        "/data/local/tmp/frida-server"
    };
    for (const auto& path : paths) {
        if (FileExists(path)) return true;
    }
    return false;
}

bool IsSelinuxEnforcing() {
    std::ifstream file("/sys/fs/selinux/enforce");
    if (!file.is_open()) return true;
    std::string line;
    if (!std::getline(file, line)) return true;
    const std::string value = Trim(line);
    if (value == "0") return false;
    return true;
}

bool IsBootChainUntrusted() {
    const std::string verifiedBootState = ToLower(GetSystemProperty("ro.boot.verifiedbootstate"));
    const std::string vbmetaState = ToLower(GetSystemProperty("ro.boot.vbmeta.device_state"));
    const std::string flashLocked = Trim(GetSystemProperty("ro.boot.flash.locked"));
    const std::string verityMode = ToLower(GetSystemProperty("ro.boot.veritymode"));
    const std::string buildTags = ToLower(GetSystemProperty("ro.build.tags"));
    const std::string debuggable = Trim(GetSystemProperty("ro.debuggable"));
    const std::string secure = Trim(GetSystemProperty("ro.secure"));

    int strong = 0;
    int weak = 0;

    if (verifiedBootState == "orange" || verifiedBootState == "yellow" || verifiedBootState == "red") {
        ++strong;
    } else if (!verifiedBootState.empty() && verifiedBootState != "green") {
        ++weak;
    }
    if (vbmetaState == "unlocked") ++strong;
    if (flashLocked == "0") ++strong;
    if (verityMode == "disabled" || verityMode == "logging" || verityMode == "eio") {
        ++strong;
    } else if (!verityMode.empty() && verityMode != "enforcing") {
        ++weak;
    }
    if (buildTags.find("test-keys") != std::string::npos) ++weak;
    if (debuggable == "1") ++weak;
    if (secure == "0") ++strong;

    if (strong >= 2) return true;
    if (strong >= 1 && weak >= 1) return true;
    return false;
}

bool HasProxyEnv() {
    const std::vector<const char*> keys = {
        "http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"
    };
    for (const auto* key : keys) {
        const char* value = std::getenv(key);
        if (value != nullptr && value[0] != '\0') return true;
    }
    return false;
}

bool HasWritableSystemPartition() {
    std::ifstream file("/proc/mounts");
    if (!file.is_open()) return false;
    std::string line;
    while (std::getline(file, line)) {
        const std::string lower = ToLower(line);
        if (
            lower.find(" /system ") == std::string::npos &&
            lower.find(" /vendor ") == std::string::npos &&
            lower.find(" /product ") == std::string::npos
        ) {
            continue;
        }
        if (
            lower.find(" rw,") != std::string::npos ||
            lower.rfind(" rw", lower.size() - 1) != std::string::npos
        ) {
            return true;
        }
    }
    return false;
}

bool CanConnectLocalPort(uint16_t port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return false;
    struct sockaddr_in addr {};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    struct timeval timeout {};
    timeout.tv_sec = 0;
    timeout.tv_usec = 250000;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));

    int result = connect(fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr));
    close(fd);
    return result == 0;
}

std::string DetectRisk(JNIEnv* env, const std::string& apkPath) {
    const std::string sentinelRisk = QuerySentinelStartupRisk(env);
    if (!sentinelRisk.empty()) {
        return sentinelRisk;
    }
    const std::string identityRisk = DetectRuntimeIdentityRisk(env);
    if (!identityRisk.empty()) {
        return identityRisk;
    }
    if (HasInlineFunctionPatch()) {
        return PackRisk(kCodeHookArtifact, "native:fn-inline-patch");
    }
    if (HasFunctionOriginMismatch()) {
        return PackRisk(kCodeHookArtifact, "native:fn-origin-mismatch");
    }
    if (HasRwxMemoryPage()) {
        const int strikes = ++gRwxConsecutiveHits;
        if (strikes >= kRwxStrikeThreshold) {
            return PackRisk(kCodeHookArtifact, "native:maps-rwx-page");
        }
    } else {
        gRwxConsecutiveHits.store(0);
    }
    if (HasUnexpectedExecutableAnonymousMap()) {
        return PackRisk(kCodeHookArtifact, "native:maps-anon-exec");
    }
    if (!VerifyCoreSoMemoryIntegrity()) {
        return PackRisk(kCodeHookArtifact, "native:so-memory-mismatch");
    }
    if (!VerifyTrapPageIntegrity()) {
        return PackRisk(kCodeHookArtifact, "native:trap-page-compromised");
    }

    // Environment monitoring (root/frida/proxy/debugger heuristics) intentionally disabled.
    // Keep signature/integrity checks below fail-closed.
    if (apkPath.empty() || !FileExists(apkPath)) {
        return PackRisk(kCodeIntegrity, "native:apk-path-invalid");
    }
    const std::string topologyRisk = AuditApkRuntimeTopology(env, apkPath);
    if (!topologyRisk.empty()) {
        return topologyRisk;
    }
    return "";
}

jstring NativeDetectRisk(JNIEnv* env, jobject /*thiz*/, jstring apkPathJ) {
    const char* apkPathC = apkPathJ ? env->GetStringUTFChars(apkPathJ, nullptr) : nullptr;
    std::string apkPath = apkPathC ? apkPathC : "";
    if (apkPathC) env->ReleaseStringUTFChars(apkPathJ, apkPathC);
    const std::string risk = DetectRisk(env, apkPath);
    return env->NewStringUTF(risk.c_str());
}

jstring NativeIssueCapability(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring apkPathJ,
    jlong nonceJ,
    jstring peerTokenJ
) {
    const std::string apkPath = JStringToStd(env, apkPathJ);
    if (apkPath.empty()) return env->NewStringUTF("");
    const std::string peerToken = JStringToStd(env, peerTokenJ);
    if (peerToken.empty()) return env->NewStringUTF("");
    const std::string risk = DetectRisk(env, apkPath);
    if (!risk.empty()) return env->NewStringUTF("");

    const jlong proof = NativeProbe(env, nullptr, nonceJ ^ static_cast<jlong>(kProbeSecret));
    if (proof == 0) return env->NewStringUTF("");

    std::ostringstream payload;
    payload
        << "g1|"
        << static_cast<long long>(nonceJ) << "|"
        << peerToken << "|"
        << apkPath << "|"
        << static_cast<long long>(proof) << "|"
        << reinterpret_cast<uintptr_t>(NativeDetectRisk) << "|"
        << reinterpret_cast<uintptr_t>(NativeProbe);
    const std::string token = Hash64HexText(payload.str());
    return env->NewStringUTF(token.c_str());
}

jlong NativeProbe(JNIEnv* env, jobject /*thiz*/, jlong seed) {
    if (!QuerySentinelStartupRisk(env).empty()) return 0;
    if (HasInlineFunctionPatch()) return 0;
    if (HasFunctionOriginMismatch()) return 0;
    uint64_t acc = static_cast<uint64_t>(seed) ^ kProbeSecret;
    const auto bytesA = SnapshotFunctionBytes(reinterpret_cast<const void*>(NativeDetectRisk), 24);
    const auto bytesB = SnapshotFunctionBytes(reinterpret_cast<const void*>(NativeCrashNow), 24);
    const auto bytesC = SnapshotFunctionBytes(reinterpret_cast<const void*>(NativeProbe), 24);

    for (uint8_t b : bytesA) acc = ((acc << 5) | (acc >> 59)) ^ static_cast<uint64_t>(b);
    for (uint8_t b : bytesB) acc = ((acc << 7) | (acc >> 57)) ^ static_cast<uint64_t>(b);
    for (uint8_t b : bytesC) acc = ((acc << 11) | (acc >> 53)) ^ static_cast<uint64_t>(b);

    acc ^= static_cast<uint64_t>(reinterpret_cast<uintptr_t>(NativeDetectRisk)) * 0x100000001b3ull;
    acc ^= static_cast<uint64_t>(reinterpret_cast<uintptr_t>(NativeCrashNow)) * 0xc3a5c85c97cb3127ull;
    acc ^= static_cast<uint64_t>(reinterpret_cast<uintptr_t>(NativeProbe)) * 0x9ae16a3b2f90404full;
    acc ^= (acc >> 33);
    acc *= 0xff51afd7ed558ccdull;
    acc ^= (acc >> 33);
    return static_cast<jlong>(acc);
}

void NativeCrashNow(JNIEnv* /*env*/, jobject /*thiz*/, jint code) {
    volatile int* p = nullptr;
    *p = static_cast<int>(code);
    std::abort();
}

jstring NativeDescribeSelf(JNIEnv* env, jobject /*thiz*/) {
    Dl_info info {};
    if (dladdr(reinterpret_cast<const void*>(NativeDetectRisk), &info) == 0) {
        return env->NewStringUTF("dladdr=0");
    }
    const char* path = info.dli_fname ? info.dli_fname : "";
    const uintptr_t base = reinterpret_cast<uintptr_t>(info.dli_fbase);
    const uintptr_t fn = reinterpret_cast<uintptr_t>(reinterpret_cast<const void*>(NativeDetectRisk));
    std::ostringstream out;
    out << "path=" << path << ";base=0x" << std::hex << base << ";fn=0x" << fn;
    return env->NewStringUTF(out.str().c_str());
}

}  // namespace

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    (void)prctl(PR_SET_DUMPABLE, 0, 0, 0, 0);
    (void)prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    InitTrapPage();
    InitDecoyRegions();

    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }

    jclass bridge = env->FindClass(kBridgeClass);
    if (bridge == nullptr) {
        return JNI_ERR;
    }

    const JNINativeMethod methods[] = {
        {"x", "(Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(NativeDetectRisk)},
        {"p", "(J)J", reinterpret_cast<void*>(NativeProbe)},
        {"k", "(I)V", reinterpret_cast<void*>(NativeCrashNow)},
        {"s", "(Ljava/lang/String;JLjava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(NativeIssueCapability)}
    };

    if (env->RegisterNatives(bridge, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK) {
        return JNI_ERR;
    }

    // Optional diagnostics entrypoint: do not fail core startup if d() was stripped by minification.
    jmethodID midDescribe = env->GetMethodID(bridge, "d", "()Ljava/lang/String;");
    if (midDescribe != nullptr) {
        const JNINativeMethod optionalMethods[] = {
            {"d", "()Ljava/lang/String;", reinterpret_cast<void*>(NativeDescribeSelf)}
        };
        if (env->RegisterNatives(bridge, optionalMethods, sizeof(optionalMethods) / sizeof(optionalMethods[0])) != JNI_OK) {
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    } else if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }

    gBaselineNativeDetectRisk = SnapshotFunctionBytes(
        reinterpret_cast<const void*>(NativeDetectRisk),
        kIntegrityFunctionProbeSize
    );
    gBaselineNativeCrashNow = SnapshotFunctionBytes(
        reinterpret_cast<const void*>(NativeCrashNow),
        kIntegrityFunctionProbeSize
    );
    gBaselineNativeProbe = SnapshotFunctionBytes(
        reinterpret_cast<const void*>(NativeProbe),
        kIntegrityFunctionProbeSize
    );

    return JNI_VERSION_1_6;
}
