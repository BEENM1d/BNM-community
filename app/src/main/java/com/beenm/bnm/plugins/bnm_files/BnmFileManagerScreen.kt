package com.beenm.bnm.plugins.bnm_files

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beenm.bnm.core.BnmAppShell
import com.beenm.bnm.ui.components.BnmEmptyState
import com.beenm.bnm.ui.components.BnmPanelCard
import com.beenm.bnm.ui.components.BnmPrimaryButton
import com.beenm.bnm.ui.components.BnmSecondaryButton
import com.beenm.bnm.ui.components.BnmSectionTitle
import com.beenm.bnm.ui.components.BnmStatusBadge
import com.beenm.bnm.ui.components.BnmText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 文件管理页：浏览 / 新建 / 删除 / 重命名 / 编辑 / 搜索 BNM 目录下的文件。
 *
 * 目录操作全部走 [BnmFileOps]——页面层不直接碰 `File` 的写操作，
 * 越界和非法名字在那一层就被挡住了。
 *
 * 导航范围被限制在 BNM 根目录内：没有"上级到存储根"的路径，
 * 所以点不到 BNM 以外的地方去。
 */
@Composable
fun BnmFileManagerScreen(shell: BnmAppShell) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val root = remember { BnmFileOps.root(context) }

    var currentDir by remember { mutableStateOf(root) }
    var entries by remember { mutableStateOf<List<BnmFileOps.Entry>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<BnmFileOps.Entry>?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // 对话框状态
    var pendingNewFile by remember { mutableStateOf(false) }
    var pendingNewFolder by remember { mutableStateOf(false) }
    var pendingSearch by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<BnmFileOps.Entry?>(null) }
    var deleting by remember { mutableStateOf<BnmFileOps.Entry?>(null) }
    var editing by remember { mutableStateOf<File?>(null) }
    var editingContent by remember { mutableStateOf("") }

    fun refresh(dir: File = currentDir) {
        busy = true
        scope.launch {
            val listed = withContext(Dispatchers.IO) {
                if (dir.isDirectory) BnmFileOps.list(dir) else emptyList()
            }
            entries = listed
            busy = false
            status = if (!dir.isDirectory) {
                "目录不存在：${dir.absolutePath}"
            } else if (listed.isEmpty()) {
                "空目录"
            } else {
                "${listed.size} 项"
            }
        }
    }

    /** 社区版不做目录同步（BCT 功能仅官方版提供）。 */
    fun notifySync() = Unit

    LaunchedEffect(currentDir) { refresh(currentDir) }

    // ── 弹窗：新建文件 / 新建文件夹 / 搜索 / 重命名 / 删除 / 编辑 ──────────

    if (pendingNewFile || pendingNewFolder) {
        // 先把"这次是建文件还是建文件夹"定下来，再关弹窗：
        // 两个状态一起置 false 之后就没法从回调里判断用户点的是哪个了。
        val asFile = pendingNewFile
        NameDialog(
            title = if (asFile) "新建文件" else "新建文件夹",
            hint = if (asFile) "文件名（如 预设.txt）" else "文件夹名",
            onDismiss = { pendingNewFile = false; pendingNewFolder = false },
            onConfirm = { name ->
                pendingNewFile = false
                pendingNewFolder = false
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (asFile) BnmFileOps.createFile(currentDir, name)
                        else BnmFileOps.createDirectory(currentDir, name)
                    }
                    result.onSuccess {
                        shell.toast("已创建 ${it.name}")
                        refresh()
                        notifySync()
                    }.onFailure { shell.toast(it.message ?: "创建失败") }
                }
            }
        )
    }

    if (pendingSearch) {
        NameDialog(
            title = "搜索文件",
            hint = "文件名包含的关键字",
            onDismiss = { pendingSearch = false },
            onConfirm = { keyword ->
                pendingSearch = false
                searchQuery = keyword
                scope.launch {
                    val found = withContext(Dispatchers.IO) { BnmFileOps.search(root, keyword) }
                    searchResults = found
                    status = "搜索「$keyword」：${found.size} 项"
                }
            }
        )
    }

    renaming?.let { entry ->
        NameDialog(
            title = "重命名",
            hint = entry.name,
            initial = entry.name,
            onDismiss = { renaming = null },
            onConfirm = { newName ->
                renaming = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) { BnmFileOps.rename(entry.file, newName) }
                    result.onSuccess {
                        shell.toast("已重命名为 ${it.name}")
                        refresh()
                        notifySync()
                    }.onFailure { shell.toast(it.message ?: "重命名失败") }
                }
            }
        )
    }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除") },
            text = {
                // 确认框必须给出完整路径：只显示文件名会让人以为删的是当前目录里的同名文件。
                Text(
                    "确定删除${if (entry.isDirectory) "文件夹（含其中所有内容）" else "文件"}？\n\n${entry.file.absolutePath}\n\n" +
                        "此操作不可撤销。"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = entry.file
                        deleting = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { BnmFileOps.delete(root, target) }
                            result.onSuccess {
                                shell.toast("已删除 ${target.name}（$it 项）")
                                searchResults = null
                                refresh()
                                notifySync()
                            }.onFailure { shell.toast(it.message ?: "删除失败") }
                        }
                    }
                ) { Text("删除") }
            },
            dismissButton = {
                OutlinedButton(onClick = { deleting = null }) { Text("取消") }
            }
        )
    }

    editing?.let { file ->
        FileEditorDialog(
            file = file,
            initialContent = editingContent,
            onDismiss = { editing = null },
            onSave = { content ->
                editing = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) { BnmFileOps.writeText(file, content) }
                    result.onSuccess {
                        shell.toast("已保存 ${file.name}")
                        refresh()
                        notifySync()
                    }.onFailure { shell.toast(it.message ?: "保存失败") }
                }
            }
        )
    }

    // ── 主体 ───────────────────────────────────────────────────────────────

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BnmPanelCard(
            title = "文件管理",
            subtitle = "浏览 / 新建 / 删除 / 重命名 / 编辑"
        ) {
            BnmStatusBadge(
                text = if (root.canRead()) "可读写" else "没有访问权限",
                active = root.canRead()
            )
            BnmText(
                text = currentDir.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!root.canRead()) {
                BnmText(
                    text = "读写 BNM 目录需要「所有文件访问」权限，请到系统设置里给 BNM 授权。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        BnmPanelCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BnmSecondaryButton(
                    text = "上级",
                    modifier = Modifier.weight(1f),
                    enabled = !busy && currentDir != root,
                    onClick = {
                        // 只在根目录内回退：根的父目录不允许进入。
                        val parent = currentDir.parentFile
                        if (parent != null && BnmFileOps.underRoot(root, parent)) {
                            currentDir = parent
                        }
                    }
                )
                BnmSecondaryButton(
                    text = "刷新",
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    onClick = { searchResults = null; refresh() }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BnmPrimaryButton(
                    text = "新建文件",
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    onClick = { pendingNewFile = true }
                )
                BnmPrimaryButton(
                    text = "新建文件夹",
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    onClick = { pendingNewFolder = true }
                )
            }
            BnmSecondaryButton(
                text = if (searchResults == null) "搜索" else "退出搜索",
                enabled = !busy,
                onClick = {
                    if (searchResults != null) {
                        searchResults = null
                        searchQuery = ""
                        refresh()
                    } else {
                        pendingSearch = true
                    }
                }
            )
            BnmText(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val shown = searchResults ?: entries
        BnmSectionTitle(if (searchResults == null) "当前目录" else "搜索结果：$searchQuery")

        BnmPanelCard {
            if (shown.isEmpty()) {
                BnmEmptyState(
                    title = if (searchResults == null) "这个目录是空的" else "没有匹配的文件",
                    subtitle = if (searchResults == null) "点「新建文件」或「新建文件夹」开始" else "换个关键字试试"
                )
            } else {
                shown.forEach { entry ->
                    EntryRow(
                        entry = entry,
                        onOpen = {
                            if (entry.isDirectory) {
                                searchResults = null
                                currentDir = entry.file
                            } else {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        BnmFileOps.readText(entry.file)
                                    }
                                    result.onSuccess {
                                        editingContent = it
                                        editing = entry.file
                                    }.onFailure { shell.toast(it.message ?: "无法打开") }
                                }
                            }
                        },
                        onLongPress = { renaming = entry },
                        onDelete = { deleting = entry }
                    )
                }
            }
        }
    }
}

/** 列表里的一行：点一下打开/进入，长按重命名，右侧按钮删除。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: BnmFileOps.Entry,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onDelete: () -> Unit
) {
    val stamp = remember(entry.lastModified) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(entry.lastModified))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            BnmText(
                text = (if (entry.isDirectory) "📁 " else "📄 ") + entry.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            BnmText(
                text = "${entry.sizeLabel} · $stamp",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(onClick = onDelete) { Text("删除") }
    }
}

/** 输入一个名字的通用弹窗。 */
@Composable
private fun NameDialog(
    title: String,
    hint: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(hint) }
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("确定") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 文本编辑弹窗：只读/编辑同一个框，右下角保存。 */
@Composable
private fun FileEditorDialog(
    file: File,
    initialContent: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var content by remember(file) { mutableStateOf(initialContent) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 420.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
        },
        confirmButton = { Button(onClick = { onSave(content) }) { Text("保存") } },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("取消") } }
    )
}
