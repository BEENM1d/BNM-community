#include <jni.h>

#include <atomic>
#include <algorithm>
#include <arpa/inet.h>
#include <array>
#include <cctype>
#include <cstring>
#include <cstdint>
#include <cstdlib>
#include <cstdio>
#include <dlfcn.h>
#include <fcntl.h>
#include <fstream>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <unordered_set>
#include <sys/prctl.h>
#include <sys/system_properties.h>
#include <sys/socket.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <vector>

namespace {

constexpr const char* kBridgeClass = "com/beenm/bnm/security/Oo0oO0o0";
constexpr int kNetCapabilityInternet = 12;
constexpr int kNetCapabilityValidated = 16;
constexpr int kCodeNetwork = 1001;
constexpr int kCodeDebugger = 1002;
constexpr int kCodeVpn = 1003;
constexpr int kCodeHookArtifact = 1004;
constexpr int kCodeSignature = 1007;
constexpr int kCodeRoot = 1006;
constexpr int kCodeIntegrity = 1009;
constexpr const char* kGuardSoName = "libo0Ooo0O0.so";
constexpr const char* kSentinelSoName = "libOoO0o00o.so";
constexpr const char* kAllowedFrameworkSo = "libandroidx.graphics.path.so";
constexpr const char* kExpectedSignSetObf =
    "6b1c6a1c626a6e6e6d1f636f6d6c191f6b6f1c1b6f6d1e1e6e6e191e1b6b196d69691b6d6e686f626f68191c691e6b1b626f1c6d1962626c19621f6d1b6e6c6d";
constexpr const char* kExpectedPackageNameObf = "39353774383f3f343774383437";
constexpr const char* kExpectedAppClassObf = "39353774383f3f343774383437741834371b2a2a";
constexpr int kObfKey = 0x5A;
constexpr char kExpectedSignerDelimiter = '+';
constexpr size_t kIntegrityFunctionProbeSize = 64;
constexpr size_t kDecoyPagesPerRegion = 16;

jstring NativeDetectRisk(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jboolean allowDebuggableJ,
    jboolean requirePayloadJ
);

jstring NativeDetectStartupRisk(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jboolean allowDebuggableJ,
    jboolean requirePayloadJ
);

jstring NativeDerivePayloadMaterial(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ
);

jstring NativeIssueCapability(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jlong nonceJ
);

jstring NativeDescribeSelf(JNIEnv* env, jobject thiz);

std::vector<uint8_t> gBaselineNativeDetectRisk;
std::vector<uint8_t> gBaselineNativeDetectStartupRisk;
std::atomic<int> gRwxConsecutiveHits{0};
constexpr int kRwxStrikeThreshold = 3;

struct ExecRegionBaseline {
    std::string path;
    uint64_t offset = 0;
    size_t size = 0;
    uint64_t hash = 0;
};

std::vector<ExecRegionBaseline> gBaselineExecRegions;
void* gTrapPage = nullptr;
size_t gTrapPageSize = 0;
bool gTrapPageActive = false;
size_t gDecoyPageSize = 0;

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

std::string AuditApkStructure(JNIEnv* env, const std::string& apkPath, bool requirePayload);
std::string DigestSha256Hex(JNIEnv* env, const std::vector<uint8_t>& data);
bool IsSelinuxEnforcing();
bool IsBootChainUntrusted();
bool HasRootBinaryArtifact();
bool HasWritableSystemPartition();

std::string ToLower(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return value;
}

std::string ToUpper(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char c) {
        return static_cast<char>(std::toupper(c));
    });
    return value;
}

bool StartsWith(const std::string& text, const std::string& prefix) {
    return text.size() >= prefix.size() && text.compare(0, prefix.size(), prefix) == 0;
}

bool EndsWith(const std::string& text, const std::string& suffix) {
    return text.size() >= suffix.size() && text.compare(text.size() - suffix.size(), suffix.size(), suffix) == 0;
}

bool EqualsIgnoreCase(const std::string& a, const std::string& b) {
    return ToLower(a) == ToLower(b);
}

std::string Trim(const std::string& text) {
    const auto begin = text.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) return "";
    const auto end = text.find_last_not_of(" \t\r\n");
    return text.substr(begin, end - begin + 1);
}

std::vector<std::string> SplitByChar(const std::string& text, char delimiter) {
    std::vector<std::string> out;
    std::string current;
    current.reserve(text.size());
    for (char c : text) {
        if (c == delimiter) {
            out.push_back(current);
            current.clear();
            continue;
        }
        current.push_back(c);
    }
    out.push_back(current);
    return out;
}

std::string PackRisk(int code, const std::string& detail) {
    std::ostringstream out;
    out << "c" << code << ":" << detail;
    return out.str();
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

std::string BytesToHexUpper(const std::vector<uint8_t>& data) {
    static const char* hex = "0123456789ABCDEF";
    std::string out;
    out.reserve(data.size() * 2);
    for (const auto b : data) {
        out.push_back(hex[(b >> 4) & 0x0F]);
        out.push_back(hex[b & 0x0F]);
    }
    return out;
}

bool IsHexText(const std::string& text) {
    if (text.empty()) return false;
    return std::all_of(text.begin(), text.end(), [](unsigned char c) {
        return std::isxdigit(c) != 0;
    });
}

std::string NormalizeHexUpper(const std::string& text) {
    const std::string trimmed = Trim(text);
    if (trimmed.empty() || !IsHexText(trimmed)) return "";
    return ToUpper(trimmed);
}

std::vector<std::string> NormalizeSignerSet(std::vector<std::string> signers) {
    std::vector<std::string> normalized;
    normalized.reserve(signers.size());
    for (const auto& signer : signers) {
        const std::string hex = NormalizeHexUpper(signer);
        if (!hex.empty()) normalized.push_back(hex);
    }
    std::sort(normalized.begin(), normalized.end());
    normalized.erase(std::unique(normalized.begin(), normalized.end()), normalized.end());
    return normalized;
}

struct SignatureSnapshot {
    std::string packageName;
    std::vector<std::string> signers;
};

std::string BaseName(const std::string& path) {
    const auto pos = path.find_last_of('/');
    if (pos == std::string::npos) return path;
    return path.substr(pos + 1);
}

bool FileExists(const std::string& path) {
    if (path.empty()) return false;
    const long fd = syscall(
        SYS_openat,
        AT_FDCWD,
        path.c_str(),
        O_RDONLY | O_CLOEXEC | O_NOFOLLOW,
        0
    );
    if (fd < 0) return false;
    (void)syscall(SYS_close, static_cast<int>(fd));
    return true;
}

int OpenReadonlyFd(const std::string& path) {
    if (path.empty()) return -1;
    long fd = syscall(
        SYS_openat,
        AT_FDCWD,
        path.c_str(),
        O_RDONLY | O_CLOEXEC | O_NOFOLLOW,
        0
    );
    if (fd >= 0) return static_cast<int>(fd);
    fd = syscall(SYS_openat, AT_FDCWD, path.c_str(), O_RDONLY | O_CLOEXEC, 0);
    return fd >= 0 ? static_cast<int>(fd) : -1;
}

void CloseFdQuiet(int fd) {
    if (fd >= 0) {
        (void)syscall(SYS_close, fd);
    }
}

struct ScopedFd {
    int fd = -1;
    explicit ScopedFd(int value) : fd(value) {}
    ~ScopedFd() { CloseFdQuiet(fd); }
    bool valid() const { return fd >= 0; }
};

bool ReadExactAtFd(int fd, uint64_t offset, uint8_t* out, size_t size) {
    if (fd < 0 || out == nullptr) return false;
    size_t total = 0;
    while (total < size) {
        const long read = syscall(
            SYS_pread64,
            fd,
            out + total,
            size - total,
            static_cast<off_t>(offset + total)
        );
        if (read <= 0) return false;
        total += static_cast<size_t>(read);
    }
    return true;
}

bool ReadTextFileLimited(const std::string& path, size_t maxBytes, std::string* out) {
    if (out == nullptr || maxBytes == 0) return false;
    out->clear();
    const int fd = OpenReadonlyFd(path);
    if (fd < 0) return false;
    std::array<char, 4096> buf {};
    size_t total = 0;
    while (total < maxBytes) {
        const size_t want = std::min(buf.size(), maxBytes - total);
        const long read = syscall(SYS_read, fd, buf.data(), want);
        if (read < 0) {
            CloseFdQuiet(fd);
            return false;
        }
        if (read == 0) break;
        out->append(buf.data(), static_cast<size_t>(read));
        total += static_cast<size_t>(read);
    }
    CloseFdQuiet(fd);
    return true;
}

std::vector<std::string> ReadTextLinesLimited(const std::string& path, size_t maxBytes) {
    std::vector<std::string> lines;
    std::string text;
    if (!ReadTextFileLimited(path, maxBytes, &text) || text.empty()) return lines;
    std::istringstream stream(text);
    std::string line;
    while (std::getline(stream, line)) {
        lines.push_back(line);
    }
    return lines;
}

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
    const auto lines = ReadTextLinesLimited("/proc/self/maps", 512u * 1024u);
    for (const auto& line : lines) {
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

    const int fd = OpenReadonlyFd(entry.path);
    if (fd < 0) return true;
    std::vector<uint8_t> disk(size);
    const bool ok = ReadExactAtFd(fd, entry.offset, disk.data(), disk.size());
    CloseFdQuiet(fd);
    if (!ok) return true;

    const auto* mem = reinterpret_cast<const uint8_t*>(entry.start);
    return std::memcmp(mem, disk.data(), size) == 0;
}

bool VerifyCoreSoMemoryIntegrity() {
    const auto entries = ReadSelfMapsEntries();
    bool checked = false;
    for (const auto& entry : entries) {
        if (!IsExecPerm(entry.perms)) continue;
        const std::string lowerPath = ToLower(entry.path);
        const bool target =
            lowerPath.find(ToLower(kGuardSoName)) != std::string::npos ||
            lowerPath.find(ToLower(kSentinelSoName)) != std::string::npos;
        if (!target) continue;
        if (entry.path.find("!/") != std::string::npos) continue;
        if (!FileExists(entry.path)) continue;
        checked = true;
        if (!CompareMappedRegionWithFile(entry)) return false;
    }
    return true;
}

uint64_t HashMemoryRange(const uint8_t* mem, size_t size) {
    if (mem == nullptr || size == 0) return 0;
    uint64_t hash = 14695981039346656037ull;
    constexpr uint64_t prime = 1099511628211ull;
    for (size_t i = 0; i < size; ++i) {
        hash ^= static_cast<uint64_t>(mem[i]);
        hash *= prime;
    }
    return hash;
}

std::vector<ExecRegionBaseline> SnapshotCoreExecRegionBaseline() {
    std::vector<ExecRegionBaseline> out;
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (!IsExecPerm(entry.perms)) continue;
        if (entry.path.empty()) continue;
        const std::string lower = ToLower(entry.path);
        const bool isTarget =
            lower.find(ToLower(kGuardSoName)) != std::string::npos ||
            lower.find(ToLower(kSentinelSoName)) != std::string::npos;
        if (!isTarget) continue;
        const size_t size = static_cast<size_t>(entry.end - entry.start);
        if (size == 0 || size > (8u * 1024u * 1024u)) continue;
        const auto* mem = reinterpret_cast<const uint8_t*>(entry.start);
        ExecRegionBaseline baseline;
        baseline.path = entry.path;
        baseline.offset = entry.offset;
        baseline.size = size;
        baseline.hash = HashMemoryRange(mem, size);
        out.push_back(std::move(baseline));
    }
    std::sort(out.begin(), out.end(), [](const ExecRegionBaseline& a, const ExecRegionBaseline& b) {
        if (a.path != b.path) return a.path < b.path;
        if (a.offset != b.offset) return a.offset < b.offset;
        return a.size < b.size;
    });
    return out;
}

bool VerifyCoreExecRegionBaseline() {
    if (gBaselineExecRegions.empty()) return false;
    const auto current = SnapshotCoreExecRegionBaseline();
    if (current.size() != gBaselineExecRegions.size()) return false;
    for (size_t i = 0; i < current.size(); ++i) {
        const auto& lhs = current[i];
        const auto& rhs = gBaselineExecRegions[i];
        if (lhs.path != rhs.path) return false;
        if (lhs.offset != rhs.offset) return false;
        if (lhs.size != rhs.size) return false;
        if (lhs.hash != rhs.hash) return false;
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
    if (IsFunctionPatched(reinterpret_cast<const void*>(NativeDetectStartupRisk), gBaselineNativeDetectStartupRisk)) {
        return true;
    }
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
    if (!FunctionBelongsToExpectedLibrary(reinterpret_cast<const void*>(NativeDetectRisk), kSentinelSoName)) {
        return true;
    }
    if (!FunctionBelongsToExpectedLibrary(reinterpret_cast<const void*>(NativeDetectStartupRisk), kSentinelSoName)) {
        return true;
    }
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

std::string GetSystemProperty(const char* key) {
    char value[PROP_VALUE_MAX];
    const int len = __system_property_get(key, value);
    if (len <= 0) return "";
    return std::string(value, static_cast<size_t>(len));
}

bool IsDexEntryName(const std::string& lowerName) {
    if (!StartsWith(lowerName, "classes") || !EndsWith(lowerName, ".dex")) return false;
    if (lowerName == "classes.dex") return true;
    const std::string mid = lowerName.substr(7, lowerName.size() - 11);
    if (mid.empty()) return false;
    return std::all_of(mid.begin(), mid.end(), [](unsigned char c) { return std::isdigit(c) != 0; });
}

std::string Hash64Hex(const std::string& filePath) {
    ScopedFd fd(OpenReadonlyFd(filePath));
    if (!fd.valid()) return "";
    uint64_t hash = 14695981039346656037ull;
    constexpr uint64_t prime = 1099511628211ull;
    std::array<char, 8192> buffer {};
    while (true) {
        const long read = syscall(SYS_read, fd.fd, buffer.data(), buffer.size());
        if (read < 0) {
            return "";
        }
        if (read == 0) break;
        for (long i = 0; i < read; ++i) {
            hash ^= static_cast<unsigned char>(buffer[i]);
            hash *= prime;
        }
    }
    std::ostringstream out;
    out << std::hex << std::nouppercase << hash;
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

constexpr uint32_t kZipLocalFileHeaderSig = 0x04034b50u;
constexpr uint32_t kZipCentralDirHeaderSig = 0x02014b50u;
constexpr uint32_t kZipEocdSig = 0x06054b50u;
constexpr uint32_t kApkSigV2BlockId = 0x7109871au;
constexpr uint32_t kApkSigV3BlockId = 0xf05368c0u;
constexpr uint32_t kApkSigV31BlockId = 0x1b93ad61u;
constexpr size_t kZipEocdMinSize = 22;
constexpr size_t kZipEocdMaxScan = kZipEocdMinSize + 0xFFFFu;
constexpr uint8_t kApkSigMagic[16] = {
    0x41, 0x50, 0x4b, 0x20, 0x53, 0x69, 0x67, 0x20, 0x42, 0x6c, 0x6f, 0x63, 0x6b, 0x20, 0x34, 0x32
};

struct ApkZipMeta {
    uint64_t fileSize = 0;
    uint64_t eocdOffset = 0;
    uint64_t centralDirOffset = 0;
    uint64_t centralDirSize = 0;
    uint16_t centralDirEntries = 0;
};

struct ApkV2V3SignersResult {
    bool parsed = false;
    bool hasV2V3Block = false;
    std::vector<std::string> signers;
};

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

uint64_t ReadLe64(const uint8_t* p) {
    return static_cast<uint64_t>(ReadLe32(p)) |
        (static_cast<uint64_t>(ReadLe32(p + 4)) << 32);
}

bool ReadFileRange(int fd, uint64_t offset, uint8_t* out, size_t size) {
    return ReadExactAtFd(fd, offset, out, size);
}

bool FindZipEocd(const std::string& apkPath, ApkZipMeta* outMeta) {
    if (outMeta == nullptr) return false;
    ScopedFd fd(OpenReadonlyFd(apkPath));
    if (!fd.valid()) return false;
    struct stat st {};
    if (fstat(fd.fd, &st) != 0) return false;
    const uint64_t fileSize = static_cast<uint64_t>(st.st_size);
    if (fileSize < kZipEocdMinSize) return false;

    const size_t tailSize = static_cast<size_t>(std::min<uint64_t>(fileSize, kZipEocdMaxScan));
    std::vector<uint8_t> tail(tailSize);
    if (!ReadFileRange(fd.fd, fileSize - tailSize, tail.data(), tail.size())) return false;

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
        if (eocdOffset + kZipEocdMinSize + commentLen != fileSize) return false;

        outMeta->fileSize = fileSize;
        outMeta->eocdOffset = eocdOffset;
        outMeta->centralDirOffset = centralOffset;
        outMeta->centralDirSize = centralSize;
        outMeta->centralDirEntries = entriesTotal;
        return true;
    }
    return false;
}

bool ValidateZipCentralDirectoryStructure(const std::string& apkPath, const ApkZipMeta& meta) {
    ScopedFd fd(OpenReadonlyFd(apkPath));
    if (!fd.valid()) return false;
    if (meta.centralDirOffset + meta.centralDirSize > meta.fileSize) return false;
    if (meta.centralDirOffset >= meta.fileSize) return false;

    std::vector<uint8_t> central(static_cast<size_t>(meta.centralDirSize));
    if (!central.empty() && !ReadFileRange(fd.fd, meta.centralDirOffset, central.data(), central.size())) return false;

    size_t offset = 0;
    uint32_t entryCount = 0;
    std::unordered_set<std::string> names;
    names.reserve(static_cast<size_t>(meta.centralDirEntries) + 8u);

    while (offset + 46u <= central.size()) {
        const uint8_t* header = central.data() + offset;
        if (ReadLe32(header) != kZipCentralDirHeaderSig) return false;

        const uint16_t gpFlag = ReadLe16(header + 8);
        const uint16_t method = ReadLe16(header + 10);
        const uint32_t crc32 = ReadLe32(header + 16);
        const uint32_t compSize = ReadLe32(header + 20);
        const uint32_t uncompSize = ReadLe32(header + 24);
        const uint16_t nameLen = ReadLe16(header + 28);
        const uint16_t extraLen = ReadLe16(header + 30);
        const uint16_t commentLen = ReadLe16(header + 32);
        const uint32_t localOffset = ReadLe32(header + 42);

        const size_t fullLen = 46u + static_cast<size_t>(nameLen) + extraLen + commentLen;
        if (offset + fullLen > central.size()) return false;
        if (method != 0 && method != 8) return false;
        if ((gpFlag & 0x0001u) != 0u) return false;
        if (localOffset == 0xFFFFFFFFu) return false;

        const std::string name(
            reinterpret_cast<const char*>(header + 46),
            reinterpret_cast<const char*>(header + 46 + nameLen)
        );
        if (!names.insert(name).second) return false;

        const uint64_t localHdrOffset = static_cast<uint64_t>(localOffset);
        if (localHdrOffset + 30u > meta.centralDirOffset) return false;
        uint8_t localHeader[30];
        if (!ReadFileRange(fd.fd, localHdrOffset, localHeader, sizeof(localHeader))) return false;
        if (ReadLe32(localHeader) != kZipLocalFileHeaderSig) return false;
        if (ReadLe16(localHeader + 8) != method) return false;

        const uint16_t localNameLen = ReadLe16(localHeader + 26);
        const uint16_t localExtraLen = ReadLe16(localHeader + 28);
        std::vector<uint8_t> localName(localNameLen);
        if (!localName.empty() && !ReadFileRange(fd.fd, localHdrOffset + 30u, localName.data(), localName.size())) {
            return false;
        }
        const std::string localNameText(
            reinterpret_cast<const char*>(localName.data()),
            reinterpret_cast<const char*>(localName.data() + localName.size())
        );
        if (localNameText != name) return false;

        if ((gpFlag & 0x0008u) == 0u) {
            if (ReadLe32(localHeader + 14) != crc32) return false;
            if (ReadLe32(localHeader + 18) != compSize) return false;
            if (ReadLe32(localHeader + 22) != uncompSize) return false;
        }

        const uint64_t dataStart = localHdrOffset + 30u + localNameLen + localExtraLen;
        if (dataStart > meta.centralDirOffset) return false;
        if (compSize != 0xFFFFFFFFu && dataStart + static_cast<uint64_t>(compSize) > meta.centralDirOffset) {
            return false;
        }

        offset += fullLen;
        ++entryCount;
    }

    if (offset != central.size()) return false;
    if (meta.centralDirEntries != 0 && entryCount != meta.centralDirEntries) return false;
    return true;
}

bool ReadApkSigningBlock(const std::string& apkPath, const ApkZipMeta& meta, std::vector<uint8_t>* outBlock) {
    if (outBlock == nullptr) return false;
    if (meta.centralDirOffset < 32u) return false;

    ScopedFd fd(OpenReadonlyFd(apkPath));
    if (!fd.valid()) return false;

    uint8_t footer[24];
    if (!ReadFileRange(fd.fd, meta.centralDirOffset - 24u, footer, sizeof(footer))) return false;
    if (std::memcmp(footer + 8, kApkSigMagic, sizeof(kApkSigMagic)) != 0) return false;

    const uint64_t blockSizeNoHeader = ReadLe64(footer);
    if (blockSizeNoHeader < 24u) return false;
    const uint64_t blockTotalSize = blockSizeNoHeader + 8u;
    if (blockTotalSize > meta.centralDirOffset) return false;
    const uint64_t blockOffset = meta.centralDirOffset - blockTotalSize;

    std::vector<uint8_t> block(static_cast<size_t>(blockTotalSize));
    if (!ReadFileRange(fd.fd, blockOffset, block.data(), block.size())) return false;
    if (ReadLe64(block.data()) != blockSizeNoHeader) return false;
    if (ReadLe64(block.data() + block.size() - 24u) != blockSizeNoHeader) return false;
    if (std::memcmp(block.data() + block.size() - 16u, kApkSigMagic, sizeof(kApkSigMagic)) != 0) return false;

    *outBlock = std::move(block);
    return true;
}

bool ReadLengthPrefixed32(
    const uint8_t* data,
    size_t size,
    size_t* offset,
    const uint8_t** outPtr,
    size_t* outSize
) {
    if (data == nullptr || offset == nullptr || outPtr == nullptr || outSize == nullptr) return false;
    if (*offset + 4u > size) return false;
    const uint32_t len = ReadLe32(data + *offset);
    *offset += 4u;
    if (*offset + static_cast<size_t>(len) > size) return false;
    *outPtr = data + *offset;
    *outSize = static_cast<size_t>(len);
    *offset += static_cast<size_t>(len);
    return true;
}

void ParseV2V3SignerBlock(JNIEnv* env, const uint8_t* data, size_t size, std::vector<std::string>* outSigners) {
    if (env == nullptr || data == nullptr || outSigners == nullptr) return;
    size_t signersOffset = 0;
    while (signersOffset < size) {
        const uint8_t* signer = nullptr;
        size_t signerSize = 0;
        if (!ReadLengthPrefixed32(data, size, &signersOffset, &signer, &signerSize)) break;
        if (signerSize == 0) continue;

        size_t signerOffset = 0;
        const uint8_t* signedData = nullptr;
        size_t signedDataSize = 0;
        const uint8_t* signatures = nullptr;
        size_t signaturesSize = 0;
        const uint8_t* publicKey = nullptr;
        size_t publicKeySize = 0;

        if (!ReadLengthPrefixed32(signer, signerSize, &signerOffset, &signedData, &signedDataSize)) continue;
        if (!ReadLengthPrefixed32(signer, signerSize, &signerOffset, &signatures, &signaturesSize)) continue;
        if (!ReadLengthPrefixed32(signer, signerSize, &signerOffset, &publicKey, &publicKeySize)) continue;
        (void)signatures;
        (void)signaturesSize;
        (void)publicKey;
        (void)publicKeySize;

        size_t signedDataOffset = 0;
        const uint8_t* digests = nullptr;
        size_t digestsSize = 0;
        const uint8_t* certs = nullptr;
        size_t certsSize = 0;
        const uint8_t* attrs = nullptr;
        size_t attrsSize = 0;
        if (!ReadLengthPrefixed32(signedData, signedDataSize, &signedDataOffset, &digests, &digestsSize)) continue;
        if (!ReadLengthPrefixed32(signedData, signedDataSize, &signedDataOffset, &certs, &certsSize)) continue;
        if (!ReadLengthPrefixed32(signedData, signedDataSize, &signedDataOffset, &attrs, &attrsSize)) continue;
        (void)digests;
        (void)digestsSize;
        (void)attrs;
        (void)attrsSize;

        size_t certOffset = 0;
        while (certOffset < certsSize) {
            const uint8_t* certData = nullptr;
            size_t certDataSize = 0;
            if (!ReadLengthPrefixed32(certs, certsSize, &certOffset, &certData, &certDataSize)) break;
            std::vector<uint8_t> certBytes(certData, certData + certDataSize);
            const std::string digest = DigestSha256Hex(env, certBytes);
            if (!digest.empty()) outSigners->push_back(digest);
        }
    }
}

ApkV2V3SignersResult GetArchiveV2V3Signers(JNIEnv* env, const std::string& apkPath) {
    ApkV2V3SignersResult result;
    if (env == nullptr || apkPath.empty()) return result;

    ApkZipMeta meta;
    if (!FindZipEocd(apkPath, &meta)) return result;

    std::vector<uint8_t> signingBlock;
    if (!ReadApkSigningBlock(apkPath, meta, &signingBlock)) return result;

    result.parsed = true;
    const size_t blockEnd = signingBlock.size() - 24u;
    size_t offset = 8u;
    while (offset + 8u <= blockEnd) {
        const uint64_t entryLen = ReadLe64(signingBlock.data() + offset);
        offset += 8u;
        if (entryLen < 4u) break;
        if (offset + static_cast<size_t>(entryLen) > blockEnd) break;

        const uint32_t id = ReadLe32(signingBlock.data() + offset);
        const uint8_t* value = signingBlock.data() + offset + 4u;
        const size_t valueLen = static_cast<size_t>(entryLen) - 4u;
        if (id == kApkSigV2BlockId || id == kApkSigV3BlockId || id == kApkSigV31BlockId) {
            result.hasV2V3Block = true;
            ParseV2V3SignerBlock(env, value, valueLen, &result.signers);
        }
        offset += static_cast<size_t>(entryLen);
    }
    result.signers = NormalizeSignerSet(std::move(result.signers));
    return result;
}

std::string AuditApkZipStructure(const std::string& apkPath) {
    ApkZipMeta meta;
    if (!FindZipEocd(apkPath, &meta)) return "native:apk-zip-eocd-invalid";
    if (!ValidateZipCentralDirectoryStructure(apkPath, meta)) return "native:apk-zip-structure-invalid";
    return "";
}

std::string JStringToStd(JNIEnv* env, jstring text) {
    if (text == nullptr) return "";
    const char* raw = env->GetStringUTFChars(text, nullptr);
    if (raw == nullptr) return "";
    std::string value(raw);
    env->ReleaseStringUTFChars(text, raw);
    return value;
}

std::vector<uint8_t> JByteArrayToVector(JNIEnv* env, jbyteArray array) {
    std::vector<uint8_t> out;
    if (array == nullptr) return out;
    const jsize size = env->GetArrayLength(array);
    if (size <= 0) return out;
    out.resize(static_cast<size_t>(size));
    env->GetByteArrayRegion(array, 0, size, reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jobject GetApplicationInfoObj(JNIEnv* env, jobject context) {
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return nullptr;
    jmethodID midGetApplicationInfo = env->GetMethodID(
        contextClass,
        "getApplicationInfo",
        "()Landroid/content/pm/ApplicationInfo;"
    );
    if (midGetApplicationInfo == nullptr) return nullptr;
    return env->CallObjectMethod(context, midGetApplicationInfo);
}

std::string GetNativeLibraryDir(JNIEnv* env, jobject context) {
    jobject appInfoObj = GetApplicationInfoObj(env, context);
    if (appInfoObj == nullptr) return "";
    jclass appInfoClass = env->GetObjectClass(appInfoObj);
    jfieldID fidNativeLibDir = env->GetFieldID(appInfoClass, "nativeLibraryDir", "Ljava/lang/String;");
    if (fidNativeLibDir == nullptr) return "";
    auto* nativeLibDirJ = reinterpret_cast<jstring>(env->GetObjectField(appInfoObj, fidNativeLibDir));
    return JStringToStd(env, nativeLibDirJ);
}

std::string GetSourceApkPath(JNIEnv* env, jobject context) {
    jobject appInfoObj = GetApplicationInfoObj(env, context);
    if (appInfoObj == nullptr) return "";
    jclass appInfoClass = env->GetObjectClass(appInfoObj);
    jfieldID fidSourceDir = env->GetFieldID(appInfoClass, "sourceDir", "Ljava/lang/String;");
    if (fidSourceDir == nullptr) return "";
    auto* sourceDirJ = reinterpret_cast<jstring>(env->GetObjectField(appInfoObj, fidSourceDir));
    return JStringToStd(env, sourceDirJ);
}

bool IsExtractNativeLibsEnabled(JNIEnv* env, jobject context) {
    jobject appInfoObj = GetApplicationInfoObj(env, context);
    if (appInfoObj == nullptr) return false;

    jclass appInfoClass = env->FindClass("android/content/pm/ApplicationInfo");
    if (appInfoClass == nullptr) return false;

    jfieldID fidFlags = env->GetFieldID(appInfoClass, "flags", "I");
    jfieldID fidExtractNativeLibs = env->GetStaticFieldID(appInfoClass, "FLAG_EXTRACT_NATIVE_LIBS", "I");
    if (fidFlags == nullptr || fidExtractNativeLibs == nullptr) return false;

    const jint flags = env->GetIntField(appInfoObj, fidFlags);
    const jint extractFlag = env->GetStaticIntField(appInfoClass, fidExtractNativeLibs);
    return (flags & extractFlag) != 0;
}

bool IsAppDebuggable(JNIEnv* env, jobject context) {
    jobject appInfoObj = GetApplicationInfoObj(env, context);
    if (appInfoObj == nullptr) return false;

    jclass appInfoClass = env->FindClass("android/content/pm/ApplicationInfo");
    if (appInfoClass == nullptr) return false;

    jfieldID fidFlags = env->GetFieldID(appInfoClass, "flags", "I");
    jfieldID fidDebuggable = env->GetStaticFieldID(appInfoClass, "FLAG_DEBUGGABLE", "I");
    if (fidFlags == nullptr || fidDebuggable == nullptr) return false;

    const jint flags = env->GetIntField(appInfoObj, fidFlags);
    const jint debugFlag = env->GetStaticIntField(appInfoClass, fidDebuggable);
    return (flags & debugFlag) != 0;
}

jint GetSdkInt(JNIEnv* env) {
    jclass buildVersionClass = env->FindClass("android/os/Build$VERSION");
    if (buildVersionClass == nullptr) return -1;
    jfieldID fidSdkInt = env->GetStaticFieldID(buildVersionClass, "SDK_INT", "I");
    if (fidSdkInt == nullptr) return -1;
    return env->GetStaticIntField(buildVersionClass, fidSdkInt);
}

std::string DigestSha256Hex(JNIEnv* env, const std::vector<uint8_t>& data) {
    if (data.empty()) return "";
    jclass mdClass = env->FindClass("java/security/MessageDigest");
    if (mdClass == nullptr) return "";
    jmethodID midGetInstance = env->GetStaticMethodID(
        mdClass,
        "getInstance",
        "(Ljava/lang/String;)Ljava/security/MessageDigest;"
    );
    jmethodID midDigest = env->GetMethodID(mdClass, "digest", "([B)[B");
    if (midGetInstance == nullptr || midDigest == nullptr) return "";

    auto* shaName = env->NewStringUTF("SHA-256");
    jobject mdObj = env->CallStaticObjectMethod(mdClass, midGetInstance, shaName);
    if (env->ExceptionCheck() || mdObj == nullptr) {
        env->ExceptionClear();
        return "";
    }

    jbyteArray inputJ = env->NewByteArray(static_cast<jsize>(data.size()));
    if (inputJ == nullptr) return "";
    env->SetByteArrayRegion(
        inputJ,
        0,
        static_cast<jsize>(data.size()),
        reinterpret_cast<const jbyte*>(data.data())
    );
    auto* digestJ = reinterpret_cast<jbyteArray>(env->CallObjectMethod(mdObj, midDigest, inputJ));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return "";
    }
    if (digestJ == nullptr) return "";
    return BytesToHexUpper(JByteArrayToVector(env, digestJ));
}

std::vector<std::string> DigestSignatureArray(JNIEnv* env, jobjectArray signatures) {
    std::vector<std::string> signers;
    if (signatures == nullptr) return signers;
    const jsize count = env->GetArrayLength(signatures);
    if (count <= 0) return signers;

    for (jsize i = 0; i < count; ++i) {
        jobject sigObj = env->GetObjectArrayElement(signatures, i);
        if (sigObj == nullptr) continue;
        jclass sigClass = env->GetObjectClass(sigObj);
        if (sigClass == nullptr) continue;
        jmethodID midToByteArray = env->GetMethodID(sigClass, "toByteArray", "()[B");
        if (midToByteArray == nullptr) continue;

        auto* signerBytesJ = reinterpret_cast<jbyteArray>(env->CallObjectMethod(sigObj, midToByteArray));
        if (env->ExceptionCheck() || signerBytesJ == nullptr) {
            env->ExceptionClear();
            continue;
        }
        const std::vector<uint8_t> signerBytes = JByteArrayToVector(env, signerBytesJ);
        const std::string signerSha256 = DigestSha256Hex(env, signerBytes);
        if (!signerSha256.empty()) {
            signers.push_back(signerSha256);
        }
    }

    return NormalizeSignerSet(std::move(signers));
}

jobjectArray ExtractSignaturesArray(JNIEnv* env, jobject packageInfoObj, jint sdkInt) {
    if (packageInfoObj == nullptr) return nullptr;
    jclass packageInfoClass = env->GetObjectClass(packageInfoObj);
    if (packageInfoClass == nullptr) return nullptr;

    if (sdkInt >= 28) {
        jfieldID fidSigningInfo = env->GetFieldID(
            packageInfoClass,
            "signingInfo",
            "Landroid/content/pm/SigningInfo;"
        );
        if (fidSigningInfo == nullptr) return nullptr;
        jobject signingInfoObj = env->GetObjectField(packageInfoObj, fidSigningInfo);
        if (signingInfoObj == nullptr) return nullptr;
        jclass signingInfoClass = env->GetObjectClass(signingInfoObj);
        if (signingInfoClass == nullptr) return nullptr;
        jmethodID midGetApkContentsSigners = env->GetMethodID(
            signingInfoClass,
            "getApkContentsSigners",
            "()[Landroid/content/pm/Signature;"
        );
        if (midGetApkContentsSigners == nullptr) return nullptr;
        auto* signatures = reinterpret_cast<jobjectArray>(
            env->CallObjectMethod(signingInfoObj, midGetApkContentsSigners)
        );
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        } else if (signatures != nullptr && env->GetArrayLength(signatures) > 0) {
            return signatures;
        }
    }

    jfieldID fidSignatures = env->GetFieldID(
        packageInfoClass,
        "signatures",
        "[Landroid/content/pm/Signature;"
    );
    if (fidSignatures == nullptr) return nullptr;
    auto* signatures = reinterpret_cast<jobjectArray>(env->GetObjectField(packageInfoObj, fidSignatures));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return signatures;
}

std::string GetContextPackageName(JNIEnv* env, jobject context) {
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

std::string GetPackageInfoPackageName(JNIEnv* env, jobject packageInfoObj) {
    if (packageInfoObj == nullptr) return "";
    jclass packageInfoClass = env->GetObjectClass(packageInfoObj);
    if (packageInfoClass == nullptr) return "";
    jfieldID fidPackageName = env->GetFieldID(packageInfoClass, "packageName", "Ljava/lang/String;");
    if (fidPackageName == nullptr) return "";
    auto* pkgNameJ = reinterpret_cast<jstring>(env->GetObjectField(packageInfoObj, fidPackageName));
    return JStringToStd(env, pkgNameJ);
}

SignatureSnapshot GetPackageSignSnapshot(JNIEnv* env, jobject context, const std::string& archivePath) {
    SignatureSnapshot snapshot;
    if (context == nullptr) return snapshot;

    const jint sdkInt = GetSdkInt(env);
    if (sdkInt < 0) return snapshot;

    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return snapshot;
    jmethodID midGetPackageManager = env->GetMethodID(
        contextClass,
        "getPackageManager",
        "()Landroid/content/pm/PackageManager;"
    );
    if (midGetPackageManager == nullptr) return snapshot;
    jobject pmObj = env->CallObjectMethod(context, midGetPackageManager);
    if (env->ExceptionCheck() || pmObj == nullptr) {
        env->ExceptionClear();
        return snapshot;
    }

    jclass pmClass = env->GetObjectClass(pmObj);
    if (pmClass == nullptr) return snapshot;

    jobject packageInfoObj = nullptr;
    if (archivePath.empty()) {
        jmethodID midGetPackageInfo = env->GetMethodID(
            pmClass,
            "getPackageInfo",
            "(Ljava/lang/String;I)Landroid/content/pm/PackageInfo;"
        );
        if (midGetPackageInfo == nullptr) return snapshot;

        jmethodID midGetPackageName = env->GetMethodID(contextClass, "getPackageName", "()Ljava/lang/String;");
        if (midGetPackageName == nullptr) return snapshot;
        auto* pkgNameJ = reinterpret_cast<jstring>(env->CallObjectMethod(context, midGetPackageName));
        if (env->ExceptionCheck() || pkgNameJ == nullptr) {
            env->ExceptionClear();
            return snapshot;
        }

        const jint flags = (sdkInt >= 28) ? (0x08000000 | 0x00000040) : 0x00000040;
        packageInfoObj = env->CallObjectMethod(pmObj, midGetPackageInfo, pkgNameJ, flags);
    } else {
        jmethodID midGetPackageArchiveInfo = env->GetMethodID(
            pmClass,
            "getPackageArchiveInfo",
            "(Ljava/lang/String;I)Landroid/content/pm/PackageInfo;"
        );
        if (midGetPackageArchiveInfo == nullptr) return snapshot;
        auto* apkPathJ = env->NewStringUTF(archivePath.c_str());
        if (apkPathJ == nullptr) return snapshot;

        const jint flags = (sdkInt >= 28) ? (0x08000000 | 0x00000040) : 0x00000040;
        packageInfoObj = env->CallObjectMethod(pmObj, midGetPackageArchiveInfo, apkPathJ, flags);
    }

    if (env->ExceptionCheck() || packageInfoObj == nullptr) {
        env->ExceptionClear();
        return snapshot;
    }

    snapshot.packageName = GetPackageInfoPackageName(env, packageInfoObj);
    auto* signatures = ExtractSignaturesArray(env, packageInfoObj, sdkInt);
    snapshot.signers = DigestSignatureArray(env, signatures);
    return snapshot;
}

std::vector<std::string> DecodeExpectedSigners() {
    const std::string decoded = DecodeXorHex(kExpectedSignSetObf, kObfKey);
    if (decoded.empty()) return {};
    return NormalizeSignerSet(SplitByChar(decoded, kExpectedSignerDelimiter));
}

std::string DecodeExpectedPackageName() {
    return Trim(DecodeXorHex(kExpectedPackageNameObf, kObfKey));
}

std::string DecodeExpectedAppClassName() {
    return Trim(DecodeXorHex(kExpectedAppClassObf, kObfKey));
}

std::string GetRuntimeAppClassName(JNIEnv* env, jobject context) {
    jobject appInfoObj = GetApplicationInfoObj(env, context);
    if (appInfoObj == nullptr) return "";
    jclass appInfoClass = env->GetObjectClass(appInfoObj);
    if (appInfoClass == nullptr) return "";
    jfieldID fidClassName = env->GetFieldID(appInfoClass, "className", "Ljava/lang/String;");
    if (fidClassName == nullptr) return "";
    auto* classNameJ = reinterpret_cast<jstring>(env->GetObjectField(appInfoObj, fidClassName));
    return JStringToStd(env, classNameJ);
}

std::vector<std::string> GetRuntimeDexPaths(JNIEnv* env, jobject context) {
    std::vector<std::string> out;
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return out;
    jmethodID midGetClassLoader = env->GetMethodID(contextClass, "getClassLoader", "()Ljava/lang/ClassLoader;");
    if (midGetClassLoader == nullptr) return out;
    jobject classLoaderObj = env->CallObjectMethod(context, midGetClassLoader);
    if (env->ExceptionCheck() || classLoaderObj == nullptr) {
        env->ExceptionClear();
        return out;
    }

    jclass baseDexClassLoaderClass = env->FindClass("dalvik/system/BaseDexClassLoader");
    if (baseDexClassLoaderClass == nullptr) return out;
    if (!env->IsInstanceOf(classLoaderObj, baseDexClassLoaderClass)) return out;

    jfieldID fidPathList = env->GetFieldID(baseDexClassLoaderClass, "pathList", "Ldalvik/system/DexPathList;");
    if (fidPathList == nullptr) return out;
    jobject pathListObj = env->GetObjectField(classLoaderObj, fidPathList);
    if (pathListObj == nullptr) return out;

    jclass dexPathListClass = env->GetObjectClass(pathListObj);
    if (dexPathListClass == nullptr) return out;
    jfieldID fidDexElements = env->GetFieldID(dexPathListClass, "dexElements", "[Ldalvik/system/DexPathList$Element;");
    if (fidDexElements == nullptr) return out;
    auto* dexElements = reinterpret_cast<jobjectArray>(env->GetObjectField(pathListObj, fidDexElements));
    if (dexElements == nullptr) return out;

    const jsize count = env->GetArrayLength(dexElements);
    if (count <= 0) return out;
    for (jsize i = 0; i < count; ++i) {
        jobject elementObj = env->GetObjectArrayElement(dexElements, i);
        if (elementObj == nullptr) continue;
        jclass elementClass = env->GetObjectClass(elementObj);
        if (elementClass == nullptr) continue;
        jfieldID fidDexFile = env->GetFieldID(elementClass, "dexFile", "Ldalvik/system/DexFile;");
        if (fidDexFile == nullptr) continue;
        jobject dexFileObj = env->GetObjectField(elementObj, fidDexFile);
        if (dexFileObj == nullptr) continue;
        jclass dexFileClass = env->GetObjectClass(dexFileObj);
        if (dexFileClass == nullptr) continue;
        jmethodID midGetName = env->GetMethodID(dexFileClass, "getName", "()Ljava/lang/String;");
        if (midGetName == nullptr) continue;
        auto* nameJ = reinterpret_cast<jstring>(env->CallObjectMethod(dexFileObj, midGetName));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            continue;
        }
        const std::string path = JStringToStd(env, nameJ);
        if (!path.empty()) {
            out.push_back(path);
        }
    }
    std::sort(out.begin(), out.end());
    out.erase(std::unique(out.begin(), out.end()), out.end());
    return out;
}

std::vector<std::string> CollectComponentNamesFromArray(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> out;
    if (array == nullptr) return out;
    const jsize count = env->GetArrayLength(array);
    if (count <= 0) return out;
    for (jsize i = 0; i < count; ++i) {
        jobject item = env->GetObjectArrayElement(array, i);
        if (item == nullptr) continue;
        jclass infoClass = env->GetObjectClass(item);
        if (infoClass == nullptr) continue;
        jfieldID fidName = env->GetFieldID(infoClass, "name", "Ljava/lang/String;");
        if (fidName == nullptr) continue;
        auto* nameJ = reinterpret_cast<jstring>(env->GetObjectField(item, fidName));
        const std::string name = JStringToStd(env, nameJ);
        if (!name.empty()) out.push_back(name);
    }
    std::sort(out.begin(), out.end());
    out.erase(std::unique(out.begin(), out.end()), out.end());
    return out;
}

bool ContainsExact(const std::vector<std::string>& values, const std::string& value) {
    return std::binary_search(values.begin(), values.end(), value);
}

std::vector<std::string> GetDeclaredComponentNames(JNIEnv* env, jobject context) {
    std::vector<std::string> names;
    jclass contextClass = env->GetObjectClass(context);
    if (contextClass == nullptr) return names;
    jmethodID midGetPackageManager = env->GetMethodID(
        contextClass,
        "getPackageManager",
        "()Landroid/content/pm/PackageManager;"
    );
    jmethodID midGetPackageName = env->GetMethodID(
        contextClass,
        "getPackageName",
        "()Ljava/lang/String;"
    );
    if (midGetPackageManager == nullptr || midGetPackageName == nullptr) return names;
    jobject pmObj = env->CallObjectMethod(context, midGetPackageManager);
    auto* pkgNameJ = reinterpret_cast<jstring>(env->CallObjectMethod(context, midGetPackageName));
    if (env->ExceptionCheck() || pmObj == nullptr || pkgNameJ == nullptr) {
        env->ExceptionClear();
        return names;
    }

    jclass pmClass = env->GetObjectClass(pmObj);
    if (pmClass == nullptr) return names;
    jmethodID midGetPackageInfo = env->GetMethodID(
        pmClass,
        "getPackageInfo",
        "(Ljava/lang/String;I)Landroid/content/pm/PackageInfo;"
    );
    if (midGetPackageInfo == nullptr) return names;

    constexpr jint kGetActivities = 0x00000001;
    constexpr jint kGetReceivers = 0x00000002;
    constexpr jint kGetServices = 0x00000004;
    constexpr jint kGetProviders = 0x00000008;
    const jint flags = kGetActivities | kGetReceivers | kGetServices | kGetProviders;

    jobject packageInfoObj = env->CallObjectMethod(pmObj, midGetPackageInfo, pkgNameJ, flags);
    if (env->ExceptionCheck() || packageInfoObj == nullptr) {
        env->ExceptionClear();
        return names;
    }
    jclass packageInfoClass = env->GetObjectClass(packageInfoObj);
    if (packageInfoClass == nullptr) return names;

    const char* fields[] = {"activities", "receivers", "services", "providers"};
    const char* types[] = {
        "[Landroid/content/pm/ActivityInfo;",
        "[Landroid/content/pm/ActivityInfo;",
        "[Landroid/content/pm/ServiceInfo;",
        "[Landroid/content/pm/ProviderInfo;"
    };
    for (int i = 0; i < 4; ++i) {
        jfieldID fid = env->GetFieldID(packageInfoClass, fields[i], types[i]);
        if (fid == nullptr) continue;
        auto* array = reinterpret_cast<jobjectArray>(env->GetObjectField(packageInfoObj, fid));
        const auto items = CollectComponentNamesFromArray(env, array);
        names.insert(names.end(), items.begin(), items.end());
    }
    std::sort(names.begin(), names.end());
    names.erase(std::unique(names.begin(), names.end()), names.end());
    return names;
}

bool ContainsSigner(const std::vector<std::string>& signers, const std::string& signer) {
    return std::binary_search(signers.begin(), signers.end(), signer);
}

bool HasSignerIntersection(const std::vector<std::string>& a, const std::vector<std::string>& b) {
    if (a.empty() || b.empty()) return false;
    for (const auto& item : a) {
        if (ContainsSigner(b, item)) return true;
    }
    return false;
}

std::vector<std::string> GetArchiveV1CertSigners(JNIEnv* env, const std::string& apkPath) {
    std::vector<std::string> signers;
    if (apkPath.empty()) return signers;

    jclass jarFileClass = env->FindClass("java/util/jar/JarFile");
    if (jarFileClass == nullptr) return signers;
    jmethodID ctor = env->GetMethodID(jarFileClass, "<init>", "(Ljava/lang/String;Z)V");
    jmethodID midGetJarEntry = env->GetMethodID(
        jarFileClass,
        "getJarEntry",
        "(Ljava/lang/String;)Ljava/util/jar/JarEntry;"
    );
    jmethodID midGetInputStream = env->GetMethodID(
        jarFileClass,
        "getInputStream",
        "(Ljava/util/zip/ZipEntry;)Ljava/io/InputStream;"
    );
    jmethodID midCloseJar = env->GetMethodID(jarFileClass, "close", "()V");
    if (ctor == nullptr || midGetJarEntry == nullptr || midGetInputStream == nullptr || midCloseJar == nullptr) {
        return signers;
    }

    auto* apkPathJ = env->NewStringUTF(apkPath.c_str());
    if (apkPathJ == nullptr) return signers;
    jobject jarObj = env->NewObject(jarFileClass, ctor, apkPathJ, JNI_TRUE);
    if (env->ExceptionCheck() || jarObj == nullptr) {
        env->ExceptionClear();
        return signers;
    }

    auto findEntry = [&](const char* name) -> jobject {
        auto* nameJ = env->NewStringUTF(name);
        if (nameJ == nullptr) return nullptr;
        jobject entryObj = env->CallObjectMethod(jarObj, midGetJarEntry, nameJ);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }
        return entryObj;
    };

    jobject jarEntryObj = findEntry("classes.dex");
    if (jarEntryObj == nullptr) {
        jarEntryObj = findEntry("AndroidManifest.xml");
    }
    if (jarEntryObj == nullptr) {
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }

    jobject inputObj = env->CallObjectMethod(jarObj, midGetInputStream, jarEntryObj);
    if (env->ExceptionCheck() || inputObj == nullptr) {
        env->ExceptionClear();
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }

    jclass inputClass = env->FindClass("java/io/InputStream");
    if (inputClass == nullptr) {
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }
    jmethodID midRead = env->GetMethodID(inputClass, "read", "([B)I");
    jmethodID midCloseInput = env->GetMethodID(inputClass, "close", "()V");
    if (midRead == nullptr || midCloseInput == nullptr) {
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }

    jbyteArray buf = env->NewByteArray(4096);
    if (buf == nullptr) {
        env->CallVoidMethod(inputObj, midCloseInput);
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }
    while (true) {
        const jint read = env->CallIntMethod(inputObj, midRead, buf);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            break;
        }
        if (read <= 0) break;
    }
    env->CallVoidMethod(inputObj, midCloseInput);

    jclass jarEntryClass = env->FindClass("java/util/jar/JarEntry");
    if (jarEntryClass == nullptr) {
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }
    jmethodID midGetCertificates = env->GetMethodID(
        jarEntryClass,
        "getCertificates",
        "()[Ljava/security/cert/Certificate;"
    );
    if (midGetCertificates == nullptr) {
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }

    auto* certs = reinterpret_cast<jobjectArray>(env->CallObjectMethod(jarEntryObj, midGetCertificates));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->CallVoidMethod(jarObj, midCloseJar);
        return signers;
    }

    if (certs != nullptr) {
        const jsize certCount = env->GetArrayLength(certs);
        for (jsize i = 0; i < certCount; ++i) {
            jobject certObj = env->GetObjectArrayElement(certs, i);
            if (certObj == nullptr) continue;
            jclass certClass = env->GetObjectClass(certObj);
            if (certClass == nullptr) continue;
            jmethodID midGetEncoded = env->GetMethodID(certClass, "getEncoded", "()[B");
            if (midGetEncoded == nullptr) continue;
            auto* encodedJ = reinterpret_cast<jbyteArray>(env->CallObjectMethod(certObj, midGetEncoded));
            if (env->ExceptionCheck() || encodedJ == nullptr) {
                env->ExceptionClear();
                continue;
            }
            const std::string digest = DigestSha256Hex(env, JByteArrayToVector(env, encodedJ));
            if (!digest.empty()) {
                signers.push_back(digest);
            }
        }
    }

    env->CallVoidMethod(jarObj, midCloseJar);
    return NormalizeSignerSet(std::move(signers));
}

std::string DetectSignatureRisk(
    JNIEnv* env,
    jobject context,
    const std::string& apkPath,
    const bool allowDebuggable
) {
    if (context == nullptr) return PackRisk(kCodeSignature, "native:sig-context-empty");
    if (apkPath.empty()) return PackRisk(kCodeSignature, "native:sig-apk-path-empty");

    const std::string expectedPackageName = DecodeExpectedPackageName();
    const std::string expectedAppClassName = DecodeExpectedAppClassName();
    const std::vector<std::string> expectedSigners = DecodeExpectedSigners();
    if (expectedPackageName.empty() || expectedAppClassName.empty() || expectedSigners.empty()) {
        return PackRisk(kCodeSignature, "native:sig-empty");
    }

    const bool appDebuggable = IsAppDebuggable(env, context);
    if (allowDebuggable && appDebuggable) {
        const std::string buildTags = ToLower(GetSystemProperty("ro.build.tags"));
        const std::string buildType = ToLower(GetSystemProperty("ro.build.type"));
        const bool devImage =
            buildTags.find("test-keys") != std::string::npos ||
            buildType == "eng" ||
            buildType == "userdebug";
        if (devImage) {
            return "";
        }
    }

    const std::string runtimePackageName = GetContextPackageName(env, context);
    if (runtimePackageName.empty()) {
        return PackRisk(kCodeSignature, "native:sig-runtime-package-empty");
    }
    if (!EqualsIgnoreCase(runtimePackageName, expectedPackageName)) {
        return PackRisk(kCodeSignature, "native:sig-runtime-package-mismatch");
    }
    const std::string runtimeAppClassName = GetRuntimeAppClassName(env, context);
    if (runtimeAppClassName.empty()) {
        return PackRisk(kCodeSignature, "native:sig-runtime-app-class-empty");
    }
    if (!EqualsIgnoreCase(runtimeAppClassName, expectedAppClassName)) {
        return PackRisk(kCodeSignature, "native:sig-runtime-app-class-mismatch");
    }

    const std::string sourceApkPath = GetSourceApkPath(env, context);
    if (sourceApkPath.empty()) {
        return PackRisk(kCodeSignature, "native:sig-source-path-empty");
    }
    if (sourceApkPath != apkPath) {
        return PackRisk(kCodeSignature, "native:sig-source-path-mismatch");
    }
    {
        const std::vector<std::string> components = GetDeclaredComponentNames(env, context);
        if (components.empty()) {
            return PackRisk(kCodeSignature, "native:sig-components-empty");
        }
        const std::vector<std::string> required = {
            "com.beenm.bnm.MainActivity",
            "com.beenm.bnm.BnmAccessibilityService",
            "com.beenm.bnm.overlay.OverlayService",
            "com.beenm.bnm.BootReceiver",
            "com.beenm.bnm.security.SecurityInitProvider"
        };
        for (const auto& item : required) {
            if (!ContainsExact(components, item)) {
                return PackRisk(kCodeSignature, "native:sig-component-missing");
            }
        }
    }
    const std::vector<std::string> dexPaths = GetRuntimeDexPaths(env, context);
    if (dexPaths.empty()) {
        return PackRisk(kCodeSignature, "native:sig-dex-path-empty");
    }
    for (const auto& dexPath : dexPaths) {
        if (dexPath == sourceApkPath) continue;
        if (StartsWith(dexPath, "/system/") || StartsWith(dexPath, "/apex/")) continue;
        return PackRisk(kCodeSignature, "native:sig-dex-path-mismatch");
    }

    const SignatureSnapshot installed = GetPackageSignSnapshot(env, context, "");
    if (installed.packageName.empty() || installed.signers.empty()) {
        return PackRisk(kCodeSignature, "native:sig-installed-empty");
    }
    if (!EqualsIgnoreCase(installed.packageName, runtimePackageName)) {
        return PackRisk(kCodeSignature, "native:sig-installed-package-mismatch");
    }
    if (installed.signers != expectedSigners) {
        return PackRisk(kCodeSignature, "native:sig-mismatch");
    }

    const ApkV2V3SignersResult v2v3 = GetArchiveV2V3Signers(env, apkPath);
    const bool v2v3Usable = v2v3.parsed && v2v3.hasV2V3Block && !v2v3.signers.empty();
    if (v2v3Usable) {
        if (v2v3.signers != expectedSigners) {
            return PackRisk(kCodeSignature, "native:sig-v2v3-mismatch");
        }
        if (installed.signers != v2v3.signers) {
            return PackRisk(kCodeSignature, "native:sig-installed-v2v3-mismatch");
        }
    }

    const std::vector<std::string> v1Signers = GetArchiveV1CertSigners(env, apkPath);
    if (v1Signers.empty()) {
        return PackRisk(kCodeSignature, "native:sig-v1-empty");
    }
    if (!HasSignerIntersection(expectedSigners, v1Signers)) {
        return PackRisk(kCodeSignature, "native:sig-v1-mismatch");
    }

    const SignatureSnapshot archive = GetPackageSignSnapshot(env, context, apkPath);
    if (!archive.packageName.empty() && !archive.signers.empty()) {
        if (!EqualsIgnoreCase(archive.packageName, runtimePackageName)) {
            return PackRisk(kCodeSignature, "native:sig-archive-package-mismatch");
        }
        if (archive.signers != installed.signers) {
            return PackRisk(kCodeSignature, "native:sig-archive-mismatch");
        }
        // If v2/v3 extraction was unavailable, archive-vs-installed consistency is a required fallback.
        if (!v2v3Usable && archive.signers != expectedSigners) {
            return PackRisk(kCodeSignature, "native:sig-archive-fallback-mismatch");
        }
    }

    return "";
}

std::string DetectStartupSignatureRisk(JNIEnv* env) {
    jclass activityThreadClass = env->FindClass("android/app/ActivityThread");
    if (activityThreadClass == nullptr) return "";
    jmethodID midCurrentApplication = env->GetStaticMethodID(
        activityThreadClass,
        "currentApplication",
        "()Landroid/app/Application;"
    );
    if (midCurrentApplication == nullptr) return "";
    jobject appObj = env->CallStaticObjectMethod(activityThreadClass, midCurrentApplication);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return "";
    }
    if (appObj == nullptr) return "";
    const std::string sourceApkPath = GetSourceApkPath(env, appObj);
    if (sourceApkPath.empty()) return "";
    return DetectSignatureRisk(env, appObj, sourceApkPath, false);
}

std::string DetectStartupStructureRisk(JNIEnv* env) {
    jclass activityThreadClass = env->FindClass("android/app/ActivityThread");
    if (activityThreadClass == nullptr) return "";
    jmethodID midCurrentApplication = env->GetStaticMethodID(
        activityThreadClass,
        "currentApplication",
        "()Landroid/app/Application;"
    );
    if (midCurrentApplication == nullptr) return "";
    jobject appObj = env->CallStaticObjectMethod(activityThreadClass, midCurrentApplication);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return "";
    }
    if (appObj == nullptr) return "";
    const std::string sourceApkPath = GetSourceApkPath(env, appObj);
    if (sourceApkPath.empty()) return "";
    return AuditApkStructure(env, sourceApkPath, false);
}

bool IsNetworkReady(JNIEnv* env, jobject context) {
    jclass contextStatic = env->FindClass("android/content/Context");
    if (contextStatic == nullptr) return false;
    jfieldID fidConnectivity = env->GetStaticFieldID(
        contextStatic,
        "CONNECTIVITY_SERVICE",
        "Ljava/lang/String;"
    );
    if (fidConnectivity == nullptr) return false;
    jobject serviceName = env->GetStaticObjectField(contextStatic, fidConnectivity);
    if (serviceName == nullptr) return false;

    jclass contextClass = env->GetObjectClass(context);
    jmethodID midGetService = env->GetMethodID(
        contextClass,
        "getSystemService",
        "(Ljava/lang/String;)Ljava/lang/Object;"
    );
    if (midGetService == nullptr) return false;
    jobject cmObj = env->CallObjectMethod(context, midGetService, serviceName);
    if (cmObj == nullptr) return false;

    jclass cmClass = env->GetObjectClass(cmObj);
    jmethodID midGetActiveNetwork = env->GetMethodID(cmClass, "getActiveNetwork", "()Landroid/net/Network;");
    jmethodID midGetCaps = env->GetMethodID(
        cmClass,
        "getNetworkCapabilities",
        "(Landroid/net/Network;)Landroid/net/NetworkCapabilities;"
    );
    if (midGetActiveNetwork == nullptr || midGetCaps == nullptr) return false;

    jobject networkObj = env->CallObjectMethod(cmObj, midGetActiveNetwork);
    if (networkObj == nullptr) return false;
    jobject capsObj = env->CallObjectMethod(cmObj, midGetCaps, networkObj);
    if (capsObj == nullptr) return false;

    jclass capsClass = env->GetObjectClass(capsObj);
    jmethodID midHasCapability = env->GetMethodID(capsClass, "hasCapability", "(I)Z");
    if (midHasCapability == nullptr) return false;

    const auto internet = env->CallBooleanMethod(capsObj, midHasCapability, kNetCapabilityInternet);
    const auto validated = env->CallBooleanMethod(capsObj, midHasCapability, kNetCapabilityValidated);
    return internet == JNI_TRUE && validated == JNI_TRUE;
}

bool IsGuardMainLoaded() {
    void* handle = dlopen(kGuardSoName, RTLD_NOW | RTLD_NOLOAD);
    if (handle == nullptr) return false;
    dlclose(handle);
    return true;
}

bool IsSelfLoaded() {
    void* handle = dlopen(kSentinelSoName, RTLD_NOW | RTLD_NOLOAD);
    if (handle == nullptr) return false;
    dlclose(handle);
    return true;
}

bool HasProxyEnv() {
    const char* keys[] = {"http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"};
    for (const char* key : keys) {
        const char* value = std::getenv(key);
        if (value != nullptr && value[0] != '\0') return true;
    }
    return false;
}

int ReadTracerPid() {
    const auto lines = ReadTextLinesLimited("/proc/self/status", 64u * 1024u);
    for (const auto& line : lines) {
        if (line.rfind("TracerPid:", 0) == 0) {
            return std::atoi(line.substr(10).c_str());
        }
    }
    return -1;
}

int ReadStatusIntField(const std::string& key, int fallback) {
    const auto lines = ReadTextLinesLimited("/proc/self/status", 64u * 1024u);
    for (const auto& line : lines) {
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
    const auto lines = ReadTextLinesLimited("/proc/self/maps", 512u * 1024u);
    for (const auto& line : lines) {
        if (TextContainsHookToken(ToLower(line))) return true;
    }
    return false;
}

bool HasUnexpectedAppSoInMaps(const std::string& packageName) {
    if (packageName.empty()) return false;
    const auto lines = ReadTextLinesLimited("/proc/self/maps", 512u * 1024u);
    const std::string userRoot = "/data/user/0/" + packageName + "/";
    const std::string userDeRoot = "/data/user_de/0/" + packageName + "/";
    for (const auto& line : lines) {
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
        if (!allowed) {
            return true;
        }
    }
    return false;
}

bool HasSuspiciousExecutableMapName() {
    const auto entries = ReadSelfMapsEntries();
    for (const auto& entry : entries) {
        if (!IsExecPerm(entry.perms)) continue;
        const std::string lower = ToLower(entry.path);
        if (lower.empty()) continue;
        const bool hasMemfd = lower.find("memfd:") != std::string::npos;
        const bool hasDeleted = lower.find("(deleted)") != std::string::npos;
        if (!hasMemfd && !hasDeleted) continue;

        // ART/JIT executable memfd mappings are expected on normal Android devices.
        const bool knownRuntimeMemfd =
            lower.find("memfd:jit-cache") != std::string::npos ||
            lower.find("memfd:jit-zygote-cache") != std::string::npos ||
            lower.find("memfd:jit-profile") != std::string::npos ||
            lower.find("memfd:dalvik") != std::string::npos;
        if (hasMemfd && knownRuntimeMemfd) continue;

        if (TextContainsHookToken(lower)) return true;

        // Deleted executable .so under tmp paths is a strong hook artifact.
        if (hasDeleted && lower.find(".so") != std::string::npos) {
            if (
                lower.find("/data/local/tmp/") != std::string::npos ||
                lower.find("/dev/") != std::string::npos
            ) {
                return true;
            }
        }
    }
    return false;
}

bool EnvironContainsHookToken() {
    std::string raw;
    if (!ReadTextFileLimited("/proc/self/environ", 64u * 1024u, &raw)) return false;
    if (raw.empty()) return false;
    std::replace(raw.begin(), raw.end(), '\0', '\n');
    const std::string lower = ToLower(raw);
    if (TextContainsHookToken(lower)) return true;
    if (lower.find("ld_preload=") != std::string::npos) return true;
    if (lower.find("wrap.") != std::string::npos) return true;
    return false;
}

bool ThreadNameContainsHookToken() {
    for (int tid = 1; tid <= 32768; ++tid) {
        std::ostringstream path;
        path << "/proc/self/task/" << tid << "/comm";
        std::string line;
        if (!ReadTextFileLimited(path.str(), 256, &line)) continue;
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
    std::string line;
    if (!ReadTextFileLimited("/sys/fs/selinux/enforce", 128, &line)) return true;
    line = Trim(line);
    if (line == "0") return false;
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

bool ShouldBlockSelinuxPermissive() {
    if (IsSelinuxEnforcing()) return false;
    // Avoid false positives on permissive custom ROMs unless combined with other root signals.
    if (HasRootBinaryArtifact()) return true;
    if (IsBootChainUntrusted()) return true;
    if (HasWritableSystemPartition()) return true;
    return false;
}

bool HasWritableSystemPartition() {
    const auto lines = ReadTextLinesLimited("/proc/mounts", 512u * 1024u);
    for (const auto& line : lines) {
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

bool CanConnectLocalPort(const uint16_t port) {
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

    const int result = connect(fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr));
    close(fd);
    return result == 0;
}

bool IsVpnTransportActive(JNIEnv* env, jobject context) {
    jclass contextStatic = env->FindClass("android/content/Context");
    if (contextStatic == nullptr) return false;
    jfieldID fidConnectivity = env->GetStaticFieldID(
        contextStatic,
        "CONNECTIVITY_SERVICE",
        "Ljava/lang/String;"
    );
    if (fidConnectivity == nullptr) return false;
    jobject serviceName = env->GetStaticObjectField(contextStatic, fidConnectivity);
    if (serviceName == nullptr) return false;

    jclass contextClass = env->GetObjectClass(context);
    jmethodID midGetService = env->GetMethodID(
        contextClass,
        "getSystemService",
        "(Ljava/lang/String;)Ljava/lang/Object;"
    );
    if (midGetService == nullptr) return false;
    jobject cmObj = env->CallObjectMethod(context, midGetService, serviceName);
    if (cmObj == nullptr) return false;

    jclass cmClass = env->GetObjectClass(cmObj);
    jmethodID midGetActiveNetwork = env->GetMethodID(cmClass, "getActiveNetwork", "()Landroid/net/Network;");
    jmethodID midGetCaps = env->GetMethodID(
        cmClass,
        "getNetworkCapabilities",
        "(Landroid/net/Network;)Landroid/net/NetworkCapabilities;"
    );
    if (midGetActiveNetwork == nullptr || midGetCaps == nullptr) return false;

    jobject activeNetwork = env->CallObjectMethod(cmObj, midGetActiveNetwork);
    if (env->ExceptionCheck() || activeNetwork == nullptr) {
        env->ExceptionClear();
        return false;
    }

    jclass capsClass = env->FindClass("android/net/NetworkCapabilities");
    if (capsClass == nullptr) return false;
    jfieldID fidTransportVpn = env->GetStaticFieldID(capsClass, "TRANSPORT_VPN", "I");
    jmethodID midHasTransport = env->GetMethodID(capsClass, "hasTransport", "(I)Z");
    if (fidTransportVpn == nullptr || midHasTransport == nullptr) return false;
    const jint transportVpn = env->GetStaticIntField(capsClass, fidTransportVpn);

    jobject capsObj = env->CallObjectMethod(cmObj, midGetCaps, activeNetwork);
    if (env->ExceptionCheck() || capsObj == nullptr) {
        env->ExceptionClear();
        return false;
    }
    const auto isVpn = env->CallBooleanMethod(capsObj, midHasTransport, transportVpn);
    return isVpn == JNI_TRUE;
}

size_t MaxTokenLength(const std::vector<std::string>& tokens) {
    size_t maxLen = 0;
    for (const auto& token : tokens) {
        if (token.size() > maxLen) maxLen = token.size();
    }
    return maxLen;
}

// Do NOT scan dex content for "signature killer tokens".
// Those marker strings can legitimately exist in our own app (as detection strings),
// which would cause self-false-positives and brick original builds on some devices.

std::string AuditApkStructure(JNIEnv* env, const std::string& apkPath, const bool requirePayload) {
    const std::string zipStructureRisk = AuditApkZipStructure(apkPath);
    if (!zipStructureRisk.empty()) {
        return PackRisk(kCodeIntegrity, zipStructureRisk);
    }

    jclass zipClass = env->FindClass("java/util/zip/ZipFile");
    if (zipClass == nullptr) return PackRisk(kCodeIntegrity, "native:apk-zip-open-failed");

    jmethodID ctor = env->GetMethodID(zipClass, "<init>", "(Ljava/lang/String;)V");
    jmethodID midEntries = env->GetMethodID(zipClass, "entries", "()Ljava/util/Enumeration;");
    jmethodID midGetInputStream = env->GetMethodID(
        zipClass,
        "getInputStream",
        "(Ljava/util/zip/ZipEntry;)Ljava/io/InputStream;"
    );
    jmethodID midClose = env->GetMethodID(zipClass, "close", "()V");
    if (ctor == nullptr || midEntries == nullptr || midGetInputStream == nullptr || midClose == nullptr) {
        return PackRisk(kCodeIntegrity, "native:apk-zip-api-missing");
    }

    jstring apkPathJ = env->NewStringUTF(apkPath.c_str());
    jobject zipObj = env->NewObject(zipClass, ctor, apkPathJ);
    if (env->ExceptionCheck() || zipObj == nullptr) {
        env->ExceptionClear();
        return PackRisk(kCodeIntegrity, "native:apk-zip-open-failed");
    }

    jclass enumClass = env->FindClass("java/util/Enumeration");
    jmethodID midHasMore = env->GetMethodID(enumClass, "hasMoreElements", "()Z");
    jmethodID midNext = env->GetMethodID(enumClass, "nextElement", "()Ljava/lang/Object;");
    jclass entryClass = env->FindClass("java/util/zip/ZipEntry");
    jmethodID midGetName = env->GetMethodID(entryClass, "getName", "()Ljava/lang/String;");
    jclass inputClass = env->FindClass("java/io/InputStream");
    jmethodID midRead = env->GetMethodID(inputClass, "read", "([B)I");
    jmethodID midCloseInput = env->GetMethodID(inputClass, "close", "()V");
    if (
        midHasMore == nullptr ||
        midNext == nullptr ||
        midGetName == nullptr ||
        midRead == nullptr ||
        midCloseInput == nullptr
    ) {
        env->CallVoidMethod(zipObj, midClose);
        return PackRisk(kCodeIntegrity, "native:apk-zip-api-missing");
    }

    jobject enumeration = env->CallObjectMethod(zipObj, midEntries);
    if (enumeration == nullptr) {
        env->CallVoidMethod(zipObj, midClose);
        return PackRisk(kCodeIntegrity, "native:apk-zip-enum-failed");
    }

    int dexCount = 0;
    bool extraSo = false;
    bool hasMainSo = false;
    bool hasSentinelSo = false;
    bool hasPayloadAsset = false;
    bool unknownEntry = false;
    bool unknownAssetEntry = false;
    bool hasSignatureKillerArtifact = false;

    while (env->CallBooleanMethod(enumeration, midHasMore) == JNI_TRUE) {
        jobject entryObj = env->CallObjectMethod(enumeration, midNext);
        if (entryObj == nullptr) continue;
        auto* nameJ = reinterpret_cast<jstring>(env->CallObjectMethod(entryObj, midGetName));
        const std::string name = JStringToStd(env, nameJ);
        const std::string lower = ToLower(name);

        const bool isDirectory = !lower.empty() && lower.back() == '/';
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

        if (IsDexEntryName(lower)) {
            ++dexCount;
            // Signature killer variants commonly add extra dex entries (classes2.dex etc),
            // which are already covered by dexCount checks below.
        }

        // Known MT / signature killer style artifacts by entry name.
        if (!isDirectory) {
            if (lower.find("signaturekiller") != std::string::npos || lower.find("srpatch") != std::string::npos) {
                hasSignatureKillerArtifact = true;
            }
            if (StartsWith(lower, "assets/") && lower.find("origin") != std::string::npos && EndsWith(lower, ".apk")) {
                hasSignatureKillerArtifact = true;
            }
            if (StartsWith(lower, "meta-inf/") && lower.find("guqing") != std::string::npos) {
                hasSignatureKillerArtifact = true;
            }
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

        if (StartsWith(lower, "lib/") && EndsWith(lower, ".so")) {
            const std::string soName = BaseName(lower);
            if (soName == ToLower(kGuardSoName)) {
                hasMainSo = true;
            } else if (soName == ToLower(kSentinelSoName)) {
                hasSentinelSo = true;
            } else if (soName == kAllowedFrameworkSo) {
                // allowed
            } else {
                extraSo = true;
            }
        }

        if (lower == "assets/payload/core.bin") {
            hasPayloadAsset = true;
        }
    }

    env->CallVoidMethod(zipObj, midClose);

    if (unknownEntry) return PackRisk(kCodeHookArtifact, "native:apk-unknown-entry");
    if (unknownAssetEntry) return PackRisk(kCodeHookArtifact, "native:apk-unknown-asset");
    if (hasSignatureKillerArtifact) return PackRisk(kCodeSignature, "native:apk-signature-killer-artifact");
    if (dexCount > 1) return PackRisk(kCodeHookArtifact, "native:apk-extra-dex");
    if (extraSo) return PackRisk(kCodeHookArtifact, "native:apk-extra-so");
    if (!hasMainSo || !hasSentinelSo) return PackRisk(kCodeIntegrity, "native:apk-so-missing");
    if (requirePayload && !hasPayloadAsset) return PackRisk(kCodeIntegrity, "native:payload-asset-missing");
    return "";
}

std::string DetectRisk(
    JNIEnv* env,
    jobject context,
    const std::string& apkPath,
    const bool allowDebuggable,
    const bool requirePayload,
    const bool requireNetwork,
    const bool requireLoadState
) {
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
    if (HasSuspiciousExecutableMapName()) {
        return PackRisk(kCodeHookArtifact, "native:maps-exec-deleted-or-memfd");
    }
    if (!VerifyCoreSoMemoryIntegrity()) {
        return PackRisk(kCodeHookArtifact, "native:so-memory-mismatch");
    }
    if (!gBaselineExecRegions.empty() && !VerifyCoreExecRegionBaseline()) {
        return PackRisk(kCodeHookArtifact, "native:exec-baseline-mismatch");
    }
    if (!VerifyTrapPageIntegrity()) {
        return PackRisk(kCodeHookArtifact, "native:trap-page-compromised");
    }

    // Environment monitoring (root/frida/vpn/proxy/debugger heuristics) intentionally disabled.
    // Keep signature/integrity checks below fail-closed.
    const bool appDebuggable = IsAppDebuggable(env, context);
    if (!allowDebuggable && appDebuggable) {
        return PackRisk(kCodeDebugger, "native:app-debuggable-in-release");
    }
    {
        const std::string signatureRisk = DetectSignatureRisk(env, context, apkPath, allowDebuggable);
        if (!signatureRisk.empty()) {
            return signatureRisk;
        }
    }


    // Environment monitoring (network availability) intentionally disabled.

    if (requireLoadState) {
        if (!IsGuardMainLoaded()) {
            return PackRisk(kCodeIntegrity, "native:guard-main-not-loaded");
        }
        if (!IsSelfLoaded()) {
            return PackRisk(kCodeIntegrity, "native:sentinel-not-loaded");
        }
    }

    if (apkPath.empty()) {
        return PackRisk(kCodeIntegrity, "native:apk-path-empty");
    }

    const std::string apkStructureRisk = AuditApkStructure(env, apkPath, requirePayload);
    if (!apkStructureRisk.empty()) {
        return apkStructureRisk;
    }

    const std::string apkHash = Hash64Hex(apkPath);
    if (apkHash.empty()) {
        return PackRisk(kCodeIntegrity, "native:apk-hash-failed");
    }

    if (IsExtractNativeLibsEnabled(env, context)) {
        const std::string nativeLibDir = GetNativeLibraryDir(env, context);
        if (nativeLibDir.empty()) {
            return PackRisk(kCodeIntegrity, "native:native-lib-dir-empty");
        }

        const std::string mainSo = nativeLibDir + "/" + kGuardSoName;
        const std::string sentinelSo = nativeLibDir + "/" + kSentinelSoName;
        const std::string mainSoHash = Hash64Hex(mainSo);
        const std::string sentinelSoHash = Hash64Hex(sentinelSo);
        if (mainSoHash.empty() || sentinelSoHash.empty()) {
            return PackRisk(kCodeIntegrity, "native:so-hash-failed");
        }
    }

    return "";
}

jstring NativeDetectRisk(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jboolean allowDebuggableJ,
    jboolean requirePayloadJ
) {
    (void)thiz;
    const std::string apkPath = JStringToStd(env, apkPathJ);
    const std::string risk = DetectRisk(
        env,
        context,
        apkPath,
        allowDebuggableJ == JNI_TRUE,
        requirePayloadJ == JNI_TRUE,
        true,
        true
    );
    return env->NewStringUTF(risk.c_str());
}

jstring NativeDetectStartupRisk(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jboolean allowDebuggableJ,
    jboolean requirePayloadJ
) {
    (void)thiz;
    const std::string apkPath = JStringToStd(env, apkPathJ);
    const std::string risk = DetectRisk(
        env,
        context,
        apkPath,
        allowDebuggableJ == JNI_TRUE,
        requirePayloadJ == JNI_TRUE,
        false,
        true
    );
    return env->NewStringUTF(risk.c_str());
}

std::string ResolvePayloadMaterialInternal(
    JNIEnv* env,
    jobject context,
    const std::string& apkPath
) {
    if (env == nullptr || context == nullptr || apkPath.empty()) return "";
    const std::vector<std::string> expectedSigners = DecodeExpectedSigners();
    if (expectedSigners.empty()) return "";

    const SignatureSnapshot installed = GetPackageSignSnapshot(env, context, "");
    if (installed.signers.empty()) return "";
    const std::string runtimePackageName = GetContextPackageName(env, context);
    if (runtimePackageName.empty()) return "";
    if (!EqualsIgnoreCase(installed.packageName, runtimePackageName)) return "";
    if (installed.signers != expectedSigners) return "";

    const ApkV2V3SignersResult v2v3 = GetArchiveV2V3Signers(env, apkPath);
    const bool v2v3Usable = v2v3.parsed && v2v3.hasV2V3Block && !v2v3.signers.empty();
    std::vector<std::string> materialSigners = installed.signers;
    if (v2v3Usable) {
        if (v2v3.signers != expectedSigners) return "";
        if (installed.signers != v2v3.signers) return "";
        materialSigners = v2v3.signers;
    } else {
        const std::vector<std::string> v1Signers = GetArchiveV1CertSigners(env, apkPath);
        if (v1Signers.empty()) return "";
        if (!HasSignerIntersection(expectedSigners, v1Signers)) return "";
    }

    std::ostringstream out;
    for (size_t i = 0; i < materialSigners.size(); ++i) {
        if (i > 0) out << kExpectedSignerDelimiter;
        out << materialSigners[i];
    }
    return out.str();
}

jstring NativeDerivePayloadMaterial(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ
) {
    (void)thiz;
    if (context == nullptr) return env->NewStringUTF("");
    std::string apkPath = JStringToStd(env, apkPathJ);
    if (apkPath.empty()) {
        apkPath = GetSourceApkPath(env, context);
    }
    if (apkPath.empty()) return env->NewStringUTF("");
    const std::string material = ResolvePayloadMaterialInternal(env, context, apkPath);
    return env->NewStringUTF(material.c_str());
}

jstring NativeIssueCapability(
    JNIEnv* env,
    jobject thiz,
    jobject context,
    jstring apkPathJ,
    jlong nonceJ
) {
    (void)thiz;
    if (context == nullptr) return env->NewStringUTF("");
    std::string apkPath = JStringToStd(env, apkPathJ);
    if (apkPath.empty()) {
        apkPath = GetSourceApkPath(env, context);
    }
    if (apkPath.empty()) return env->NewStringUTF("");

    // Keep this check narrower than full startup risk to reduce false positives.
    const std::string sigRisk = DetectSignatureRisk(env, context, apkPath, false);
    if (!sigRisk.empty()) return env->NewStringUTF("");
    const std::string material = ResolvePayloadMaterialInternal(env, context, apkPath);
    if (material.empty()) return env->NewStringUTF("");
    const std::string apkHash = Hash64Hex(apkPath);
    if (apkHash.empty()) return env->NewStringUTF("");

    std::ostringstream payload;
    payload
        << "s1|"
        << static_cast<long long>(nonceJ) << "|"
        << apkHash << "|"
        << material << "|"
        << reinterpret_cast<uintptr_t>(NativeDetectRisk) << "|"
        << reinterpret_cast<uintptr_t>(NativeDetectStartupRisk);
    const std::string token = Hash64HexText(payload.str());
    return env->NewStringUTF(token.c_str());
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
        {
            "y",
            "(Landroid/content/Context;Ljava/lang/String;ZZ)Ljava/lang/String;",
            reinterpret_cast<void*>(NativeDetectRisk)
        },
        {
            "u",
            "(Landroid/content/Context;Ljava/lang/String;ZZ)Ljava/lang/String;",
            reinterpret_cast<void*>(NativeDetectStartupRisk)
        },
        {
            "p",
            "(Landroid/content/Context;Ljava/lang/String;)Ljava/lang/String;",
            reinterpret_cast<void*>(NativeDerivePayloadMaterial)
        },
        {
            "c",
            "(Landroid/content/Context;Ljava/lang/String;J)Ljava/lang/String;",
            reinterpret_cast<void*>(NativeIssueCapability)
        }
    };

    if (env->RegisterNatives(bridge, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK) {
        return JNI_ERR;
    }

    // Optional diagnostics entrypoint: do not fail core startup if d() was stripped by minification.
    jmethodID midDescribe = env->GetMethodID(bridge, "d", "()Ljava/lang/String;");
    if (midDescribe != nullptr) {
        const JNINativeMethod optionalMethods[] = {
            {
                "d",
                "()Ljava/lang/String;",
                reinterpret_cast<void*>(NativeDescribeSelf)
            }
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
    gBaselineNativeDetectStartupRisk = SnapshotFunctionBytes(
        reinterpret_cast<const void*>(NativeDetectStartupRisk),
        kIntegrityFunctionProbeSize
    );
    gBaselineExecRegions = SnapshotCoreExecRegionBaseline();

    // Avoid hard-abort in JNI_OnLoad to prevent false-positive blind crashes on device-specific runtimes.
    // Startup integrity is still enforced by SecurityInitProvider/BnmApp with explicit risk codes.

    return JNI_VERSION_1_6;
}
