package com.zumi.notes.ui

import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ModeEdit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.zumi.notes.EditorActivity
import com.zumi.notes.model.PaperTemplate
import com.zumi.notes.pdf.PdfStore
import com.zumi.notes.vault.FolderOption
import com.zumi.notes.vault.ImportResult
import com.zumi.notes.vault.VaultEntry
import com.zumi.notes.vault.VaultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    store: VaultStore,
    refreshTick: Int,
    onOpenNote: (Uri, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var vaultUri by remember { mutableStateOf(store.vaultUri()) }
    var stack by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var rootName by remember { mutableStateOf("Notes") }
    var entries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var rootMissing by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var showTemplateSheet by remember { mutableStateOf(false) }
    var showNewFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var moveTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var moveOptions by remember { mutableStateOf<List<FolderOption>>(emptyList()) }
    var moveLoading by remember { mutableStateOf(false) }
    var moveError by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<VaultEntry?>(null) }

    fun importPdf(uri: Uri) {
        scope.launch {
            val dir = stack.lastOrNull() ?: store.root()
            if (dir == null) {
                snackbar.showSnackbar("Notes folder is not available")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching { store.importPdf(dir, uri) }
                    .getOrElse { ImportResult(error = it.message ?: "Could not import PDF") }
            }
            val file = result.file
            if (file != null) {
                reloadKey++
                snackbar.showSnackbar("Added \"${result.name ?: file.name ?: "PDF"}\"")
            } else {
                snackbar.showSnackbar(result.error ?: "Could not import PDF")
            }
        }
    }

    val importPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPdf(uri)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            store.setVault(uri)
            vaultUri = uri
            stack = emptyList()
            rootMissing = false
            reloadKey++
        }
    }

    LaunchedEffect(vaultUri, stack, refreshTick, reloadKey) {
        val uri = vaultUri
        if (uri == null) {
            entries = emptyList()
            loading = false
            rootMissing = false
            return@LaunchedEffect
        }
        loading = true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val root = store.root() ?: error("missing")
                val current = stack.lastOrNull() ?: root
                val list = store.list(current)
                Triple(root.name?.takeIf { it.isNotBlank() } ?: "Notes", current.exists(), list)
            }
        }
        result.onSuccess { (name, exists, list) ->
            if (!exists && stack.isNotEmpty()) {
                // The subfolder was removed outside the app; fall back to the vault root.
                stack = emptyList()
                return@onSuccess
            }
            rootName = name
            rootMissing = !exists
            entries = list
            loading = false
        }.onFailure {
            if (stack.isNotEmpty()) {
                stack = emptyList()
                return@onFailure
            }
            rootMissing = true
            entries = emptyList()
            loading = false
        }
    }

    fun createNote(template: PaperTemplate) {
        showTemplateSheet = false
        scope.launch {
            val dir = stack.lastOrNull() ?: store.root()
            if (dir == null) {
                snackbar.showSnackbar("Notes folder is not available")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = store.createEndlessNote(dir) ?: error("Could not create the PDF file")
                    PdfStore.createEndlessNote(context.applicationContext, file.uri, template)
                    file
                }
            }
            result.onSuccess { file ->
                val name = (file.name ?: "Note.pdf").replace(Regex("(?i)\\.pdf$"), "")
                onOpenNote(file.uri, name)
            }.onFailure { e ->
                snackbar.showSnackbar(e.message ?: "Could not create note")
            }
        }
    }

    fun createFolder() {
        val name = newFolderName.trim()
        showNewFolder = false
        newFolderName = ""
        if (name.isEmpty()) return
        scope.launch {
            val dir = stack.lastOrNull() ?: store.root()
            if (dir == null) {
                snackbar.showSnackbar("Notes folder is not available")
                return@launch
            }
            val created = withContext(Dispatchers.IO) { runCatching { store.createFolder(dir, name) }.getOrNull() }
            if (created == null) {
                snackbar.showSnackbar("Could not create folder \"$name\"")
            } else {
                reloadKey++
            }
        }
    }

    val rootLabel = rootName

    fun confirmDelete(target: VaultEntry) {
        deleteTarget = null
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { store.delete(target) }.getOrElse { it.message ?: "Could not delete file" }
            }
            if (error == null) {
                reloadKey++
                snackbar.showSnackbar("Deleted \"${target.name}\"")
            } else {
                snackbar.showSnackbar(error)
            }
        }
    }

    fun startRename(entry: VaultEntry) {
        renameTarget = entry
        renameText = if (entry.isFolder) entry.name else entry.name.replace(Regex("(?i)\\.pdf$"), "")
        renameError = null
    }

    fun confirmRename() {
        val target = renameTarget ?: return
        val input = renameText
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { store.rename(target, input, entries) }.getOrElse { it.message ?: "Could not rename" }
            }
            if (error == null) {
                renameTarget = null
                renameError = null
                reloadKey++
            } else {
                renameError = error
            }
        }
    }

    fun startMove(entry: VaultEntry) {
        moveTarget = entry
        moveOptions = emptyList()
        moveError = null
        moveLoading = true
        scope.launch {
            val options = withContext(Dispatchers.IO) {
                runCatching {
                    val vaultRoot = store.root() ?: return@runCatching emptyList()
                    val currentDir = stack.lastOrNull() ?: vaultRoot
                    store.listFolderOptions(vaultRoot, rootLabel, currentDir)
                }.getOrDefault(emptyList())
            }
            moveOptions = options
            moveLoading = false
        }
    }

    fun confirmMove(entry: VaultEntry, destination: DocumentFile) {
        moveError = null
        scope.launch {
            val currentDir = stack.lastOrNull() ?: store.root()
            if (currentDir == null) {
                moveError = "Notes folder is not available"
                return@launch
            }
            val error = withContext(Dispatchers.IO) {
                runCatching { store.moveFile(entry, currentDir, destination) }.getOrElse { it.message ?: "Could not move file" }
            }
            if (error == null) {
                moveTarget = null
                moveError = null
                reloadKey++
                snackbar.showSnackbar("Moved \"${entry.name}\"")
            } else {
                moveError = error
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Paper)) {
        when {
            vaultUri == null -> OnboardingScreen(onChooseFolder = { picker.launch(null) })
            rootMissing -> MissingVaultScreen(
                onChooseFolder = { picker.launch(null) },
                onRetry = { reloadKey++ },
            )
            else -> VaultContent(
                store = store,
                rootName = rootName,
                stack = stack,
                entries = entries,
                loading = loading,
                menuOpen = menuOpen,
                onMenuOpenChange = { menuOpen = it },
                onNavigateInto = { stack = stack + it },
                onNavigateTo = { depth -> stack = stack.take(depth) },
                onRefresh = { reloadKey++ },
                onChangeFolder = { picker.launch(null) },
                onNewFolder = { newFolderName = ""; showNewFolder = true; menuOpen = false },
                onNewNote = { showTemplateSheet = true },
                onImportPdf = { menuOpen = false; importPdfPicker.launch(arrayOf("application/pdf")) },
                onOpenNote = onOpenNote,
                onRenameEntry = { startRename(it) },
                onMoveEntry = { startMove(it) },
                onDeleteEntry = { deleteTarget = it },
            )
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
        )
    }

    if (showTemplateSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTemplateSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Card,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            TemplateSheetContent(onPick = { createNote(it) })
        }
    }

    if (showNewFolder) {
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            containerColor = Card,
            title = { Text("New folder", style = MaterialTheme.typography.titleLarge) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    label = { Text("Folder name") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { createFolder() }),
                )
            },
            confirmButton = {
                TextButton(onClick = { createFolder() }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolder = false }) { Text("Cancel") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null; renameError = null },
            containerColor = Card,
            title = { Text(if (target.isFolder) "Rename folder" else "Rename note", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it; renameError = null },
                        singleLine = true,
                        label = { Text("Name") },
                        isError = renameError != null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirmRename() }),
                    )
                    renameError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!target.isFolder && renameError == null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "“.pdf” is added automatically if you leave it off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmRename() }, enabled = renameText.isNotBlank()) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null; renameError = null }) { Text("Cancel") }
            },
        )
    }

    moveTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { moveTarget = null; moveError = null },
            containerColor = Card,
            title = { Text("Move note", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column {
                    Text(
                        "Move “${target.name}” to:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Muted,
                    )
                    Spacer(Modifier.height(10.dp))
                    moveError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                    }
                    when {
                        moveLoading -> Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Vermilion, strokeWidth = 3.dp)
                        }
                        moveOptions.isEmpty() -> Text(
                            "There are no other folders yet. Create one first with the New folder button, then try again.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Muted,
                        )
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(moveOptions, key = { it.dir.uri.toString() }) { option ->
                                Surface(
                                    onClick = { confirmMove(target, option.dir) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = Paper,
                                    border = BorderStroke(1.dp, Line),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Folder,
                                            contentDescription = null,
                                            tint = Color(0xFF9A6A3A),
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            option.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { moveTarget = null; moveError = null }) { Text("Close") }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Card,
            title = { Text("Delete note?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "“${target.name}” will be permanently deleted from your notes folder. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete(target) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun VaultContent(
    store: VaultStore,
    rootName: String,
    stack: List<DocumentFile>,
    entries: List<VaultEntry>,
    loading: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onNavigateInto: (DocumentFile) -> Unit,
    onNavigateTo: (Int) -> Unit,
    onRefresh: () -> Unit,
    onChangeFolder: () -> Unit,
    onNewFolder: () -> Unit,
    onNewNote: () -> Unit,
    onImportPdf: () -> Unit,
    onOpenNote: (Uri, String) -> Unit,
    onRenameEntry: (VaultEntry) -> Unit,
    onMoveEntry: (VaultEntry) -> Unit,
    onDeleteEntry: (VaultEntry) -> Unit,
) {
    Box(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().fillMaxHeight().padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "Zumi",
                        style = MaterialTheme.typography.displaySmall,
                        color = Ink,
                    )
                    Box(
                        Modifier.padding(start = 6.dp, bottom = 8.dp).size(9.dp)
                            .clip(CircleShape).background(Vermilion)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "NOTES",
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onNewFolder) {
                    Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New folder", tint = Muted)
                }
                IconButton(onClick = onImportPdf) {
                    Icon(Icons.Outlined.NoteAdd, contentDescription = "Add PDF from device", tint = Muted)
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = Muted)
                }
                Box {
                    IconButton(onClick = { onMenuOpenChange(true) }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More options", tint = Muted)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                        DropdownMenuItem(
                            text = { Text("New folder") },
                            leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                            onClick = onNewFolder,
                        )
                        DropdownMenuItem(
                            text = { Text("Add PDF from device") },
                            leadingIcon = { Icon(Icons.Outlined.NoteAdd, contentDescription = null) },
                            onClick = onImportPdf,
                        )
                        DropdownMenuItem(
                            text = { Text("Change notes folder") },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                            onClick = { onMenuOpenChange(false); onChangeFolder() },
                        )
                    }
                }
            }

            Breadcrumbs(rootName = rootName, stack = stack, onNavigateTo = onNavigateTo)
            Spacer(Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "new-note") {
                    NewNoteCard(onClick = onNewNote)
                }

                val folders = entries.filter { it.isFolder }
                val notes = entries.filter { !it.isFolder }

                if (!loading && entries.isEmpty()) {
                    item(key = "empty") {
                        EmptyFolder()
                    }
                }

                if (folders.isNotEmpty()) {
                    item(key = "folders-header") {
                        SectionHeader("Folders", folders.size)
                    }
                    items(folders, key = { "f:" + it.file.uri.toString() }) { entry ->
                        EntryRow(
                            entry = entry,
                            onClick = { onNavigateInto(entry.file) },
                            onRename = { onRenameEntry(entry) },
                            onMove = null,
                            onDelete = null,
                        )
                    }
                }

                if (notes.isNotEmpty()) {
                    item(key = "notes-header") {
                        SectionHeader("Notes", notes.size)
                    }
                    items(notes, key = { "n:" + it.file.uri.toString() }) { entry ->
                        EntryRow(
                            entry = entry,
                            onClick = {
                                val name = (entry.name).replace(Regex("(?i)\\.pdf$"), "")
                                onOpenNote(entry.file.uri, name)
                            },
                            onRename = { onRenameEntry(entry) },
                            onMove = { onMoveEntry(entry) },
                            onDelete = { onDeleteEntry(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(rootName: String, stack: List<DocumentFile>, onNavigateTo: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crumb(label = rootName, current = stack.isEmpty(), onClick = { onNavigateTo(0) })
        stack.forEachIndexed { index, dir ->
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = Muted.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp),
            )
            Crumb(
                label = dir.name ?: "Folder",
                current = index == stack.lastIndex,
                onClick = { onNavigateTo(index + 1) },
            )
        }
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (current) Ink else Color.Transparent,
        contentColor = if (current) Card else Muted,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun NewNoteCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = Ink,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Vermilion),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("New note", style = MaterialTheme.typography.titleMedium, color = Color.White, fontSize = 17.sp)
                Text(
                    "Endless paper · saved straight into your folder",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f),
                )
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title.uppercase(Locale.US), style = MaterialTheme.typography.labelSmall, color = Muted)
        Spacer(Modifier.width(6.dp))
        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = Muted.copy(alpha = 0.6f))
    }
}

@Composable
private fun EntryRow(
    entry: VaultEntry,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val context = LocalContext.current
    var rowMenuOpen by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(17.dp),
        color = Card,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val bg = if (entry.isFolder) Color(0xFFF0E7D8) else VermilionSoft
            val fg = if (entry.isFolder) Color(0xFF9A6A3A) else Vermilion
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (entry.isFolder) Icons.Outlined.Folder else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(23.dp),
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val meta = if (entry.isFolder) {
                    "Folder"
                } else {
                    val rel = if (entry.modified > 0) {
                        DateUtils.getRelativeTimeSpanString(entry.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                    } else null
                    val size = if (entry.size > 0) Formatter.formatShortFileSize(context, entry.size) else null
                    listOfNotNull("PDF", size, rel).joinToString("  ·  ")
                }
                Text(meta, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1)
            }
            Box {
                IconButton(onClick = { rowMenuOpen = true }) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = "Options for ${entry.name}",
                        tint = Muted.copy(alpha = 0.75f),
                        modifier = Modifier.size(21.dp),
                    )
                }
                DropdownMenu(expanded = rowMenuOpen, onDismissRequest = { rowMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Outlined.ModeEdit, contentDescription = null) },
                        onClick = {
                            rowMenuOpen = false
                            onRename()
                        },
                    )
                    if (onMove != null) {
                        DropdownMenuItem(
                            text = { Text("Move to…") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = {
                                rowMenuOpen = false
                                onMove()
                            },
                        )
                    }
                    if (onDelete != null) {
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                rowMenuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyFolder() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Card.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Sand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Folder, contentDescription = null, tint = Muted, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text("This folder is empty", style = MaterialTheme.typography.titleMedium, color = Ink)
            Spacer(Modifier.height(4.dp))
            Text(
                "Tap New note to start writing. PDFs and folders you add from your file manager show up here too.",
                style = MaterialTheme.typography.bodyMedium,
                color = Muted,
            )
        }
    }
}

@Composable
private fun OnboardingScreen(onChooseFolder: () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Zumi", style = MaterialTheme.typography.displaySmall, fontSize = 50.sp, lineHeight = 54.sp, color = Ink)
                Box(Modifier.padding(start = 8.dp, bottom = 12.dp).size(11.dp).clip(CircleShape).background(Vermilion))
            }
            Text("NOTES", style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(18.dp))
            Text(
                "Class notes that are just PDFs.",
                style = MaterialTheme.typography.headlineMedium,
                color = Ink,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Pick a folder as your vault. Every note lives there as a normal PDF that saves in place — no export step, no lock-in.",
                style = MaterialTheme.typography.bodyLarge,
                color = Muted,
            )
            Spacer(Modifier.height(26.dp))
            OnboardingPreview()
            Spacer(Modifier.height(26.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                FeatureRow("One folder, your vault", "Notes and subfolders are plain files. Syncthing syncs the folder directly.")
                FeatureRow("No export step", "Autosave writes standard PDF annotations into the same file.")
                FeatureRow("Editable on your PC", "Highlights, underlines, squiggles and ink stay selectable in Foxit or Xodo.")
                FeatureRow("Endless paper, real pages", "Write downward without margins; a faint seam shows where each PDF page ends.")
            }
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = onChooseFolder,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Vermilion, contentColor = Color.White),
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(21.dp))
                Spacer(Modifier.width(10.dp))
                Text("Choose notes folder", style = MaterialTheme.typography.labelLarge, fontSize = 16.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Stored on your device. Zumi Notes has no account and no network access.",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                modifier = Modifier.padding(bottom = 14.dp),
            )
        }
    }
}

@Composable
private fun FeatureRow(title: String, body: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(Vermilion)
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ink, fontSize = 15.sp)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
    }
}

/** A little illustrated page showing dotted paper, ink, highlighter and a page seam. */
@Composable
private fun OnboardingPreview() {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Card,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth().height(250.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(18.dp)) {
            Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val dotColor = Color(0xFFB9BEC7)
            val step = 18.dp.toPx()
            var y = step
            while (y < h) {
                var x = step
                while (x < w) {
                    drawCircle(dotColor, radius = 1.2.dp.toPx(), center = Offset(x, y))
                    x += step
                }
                y += step
            }
            // Highlighter swipe
            val hl = Path().apply {
                moveTo(w * 0.10f, h * 0.27f)
                cubicTo(w * 0.25f, h * 0.24f, w * 0.42f, h * 0.27f, w * 0.55f, h * 0.25f)
            }
            drawPath(hl, color = Color(0xFFF7D64A), alpha = 0.62f, style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Ink handwriting-like scribble
            val ink = Path().apply {
                moveTo(w * 0.10f, h * 0.42f)
                cubicTo(w * 0.16f, h * 0.30f, w * 0.22f, h * 0.52f, w * 0.29f, h * 0.42f)
                cubicTo(w * 0.35f, h * 0.33f, w * 0.38f, h * 0.52f, w * 0.46f, h * 0.43f)
                cubicTo(w * 0.54f, h * 0.34f, w * 0.62f, h * 0.52f, w * 0.72f, h * 0.41f)
                cubicTo(w * 0.79f, h * 0.33f, w * 0.84f, h * 0.47f, w * 0.90f, h * 0.40f)
            }
            drawPath(ink, color = Ink, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Second line of ink
            val ink2 = Path().apply {
                moveTo(w * 0.10f, h * 0.56f)
                cubicTo(w * 0.20f, h * 0.50f, w * 0.30f, h * 0.62f, w * 0.41f, h * 0.55f)
                cubicTo(w * 0.52f, h * 0.49f, w * 0.58f, h * 0.61f, w * 0.70f, h * 0.55f)
            }
            drawPath(ink2, color = Ink, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Page seam with pill
            val seamY = h * 0.70f
            drawLine(
                color = Color(0xFF9A9082),
                start = Offset(0f, seamY),
                end = Offset(w, seamY),
                strokeWidth = 1.2.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())),
            )
            val chipW = 78.dp.toPx()
            val chipH = 22.dp.toPx()
            drawRoundRect(
                color = Card,
                topLeft = Offset((w - chipW) / 2f, seamY - chipH / 2f),
                size = Size(chipW, chipH),
                cornerRadius = CornerRadius(chipH / 2f, chipH / 2f),
            )
            drawRoundRect(
                color = Line,
                topLeft = Offset((w - chipW) / 2f, seamY - chipH / 2f),
                size = Size(chipW, chipH),
                cornerRadius = CornerRadius(chipH / 2f, chipH / 2f),
                style = Stroke(width = 1.dp.toPx()),
            )
            // A stroke continuing on the next page
            val cont = Path().apply {
                moveTo(w * 0.20f, seamY - 18.dp.toPx())
                lineTo(w * 0.20f, seamY + 26.dp.toPx())
            }
            drawPath(cont, color = Ink, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
            }
            Text(
                "PAGE 2",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
                fontSize = 9.sp,
                letterSpacing = 0.9.sp,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = maxHeight * 0.70f - 7.dp),
            )
        }
    }
}

@Composable
private fun MissingVaultScreen(onChooseFolder: () -> Unit, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Sand), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = Muted, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("Can't open your notes folder", style = MaterialTheme.typography.headlineMedium, color = Ink)
            Spacer(Modifier.height(8.dp))
            Text(
                "The folder may have been moved or access was revoked. Pick it again to reconnect — your notes stay where they are.",
                style = MaterialTheme.typography.bodyLarge,
                color = Muted,
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onChooseFolder,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Vermilion, contentColor = Color.White),
            ) {
                Text("Choose notes folder")
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("Try again", color = Muted) }
        }
    }
}

@Composable
private fun TemplateSheetContent(onPick: (PaperTemplate) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 30.dp)) {
        Text("New note", style = MaterialTheme.typography.headlineMedium, color = Ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "Endless vertical paper on A4 pages. Pick a background — you can write straight away.",
            style = MaterialTheme.typography.bodyMedium,
            color = Muted,
        )
        Spacer(Modifier.height(18.dp))
        val templates = PaperTemplate.entries
        for (row in templates.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { template ->
                    TemplateCard(template = template, modifier = Modifier.weight(1f), onClick = { onPick(template) })
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun TemplateCard(template: PaperTemplate, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = Paper,
        border = BorderStroke(1.dp, Line),
        modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp)) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.White,
                border = BorderStroke(1.dp, Line),
                modifier = Modifier.fillMaxWidth().height(104.dp),
            ) {
                Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                    val w = size.width
                    val h = size.height
                    val lineColor = Color(0xFFC2C7D0)
                    val step = 12.dp.toPx()
                    when (template) {
                        PaperTemplate.BLANK -> Unit
                        PaperTemplate.LINED -> {
                            var y = step
                            while (y < h) {
                                drawLine(lineColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                                y += step
                            }
                        }
                        PaperTemplate.DOTTED -> {
                            var y = step
                            while (y < h) {
                                var x = step
                                while (x < w) {
                                    drawCircle(Color(0xFF9AA2AE), radius = 1.1.dp.toPx(), center = Offset(x, y))
                                    x += step
                                }
                                y += step
                            }
                        }
                        PaperTemplate.GRID -> {
                            var y = step
                            while (y < h) {
                                drawLine(lineColor, Offset(0f, y), Offset(w, y), strokeWidth = 0.9.dp.toPx())
                                y += step
                            }
                            var x = step
                            while (x < w) {
                                drawLine(lineColor, Offset(x, 0f), Offset(x, h), strokeWidth = 0.9.dp.toPx())
                                x += step
                            }
                        }
                        PaperTemplate.CORNELL_DOTS -> {
                            var y = step
                            while (y < h) {
                                var x = step
                                while (x < w) {
                                    drawCircle(Color(0xFF9AA2AE), radius = 1.1.dp.toPx(), center = Offset(x, y))
                                    x += step
                                }
                                y += step
                            }
                            val divider = Color(0xFFA8B0BD)
                            val dividerWidth = 1.dp.toPx()
                            val headerY = h * 0.16f
                            val summaryY = h * 0.80f
                            val cueX = w * 0.30f
                            drawLine(divider, Offset(0f, headerY), Offset(w, headerY), strokeWidth = dividerWidth)
                            drawLine(divider, Offset(0f, summaryY), Offset(w, summaryY), strokeWidth = dividerWidth)
                            drawLine(divider, Offset(cueX, headerY), Offset(cueX, summaryY), strokeWidth = dividerWidth)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(template.label, style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}
