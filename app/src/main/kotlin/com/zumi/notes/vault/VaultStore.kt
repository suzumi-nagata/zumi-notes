package com.zumi.notes.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VaultEntry(
    val file: DocumentFile,
    val name: String,
    val isFolder: Boolean,
    val modified: Long,
    val size: Long,
)

data class FolderOption(
    val dir: DocumentFile,
    val label: String,
)

data class ImportResult(
    val file: DocumentFile? = null,
    val name: String? = null,
    val error: String? = null,
)

class VaultStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun vaultUri(): Uri? = prefs.getString(KEY_URI, null)?.let { Uri.parse(it) }

    fun setVault(uri: Uri) {
        prefs.edit().putString(KEY_URI, uri.toString()).apply()
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Some providers only grant read, or the grant is already held.
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
        }
    }

    fun clearVault() {
        prefs.edit().remove(KEY_URI).apply()
    }

    fun root(): DocumentFile? {
        val uri = vaultUri() ?: return null
        return try {
            DocumentFile.fromTreeUri(context, uri)?.takeIf { it.exists() && it.isDirectory }
        } catch (_: Exception) {
            null
        }
    }

    fun rootName(): String = root()?.name?.takeIf { it.isNotBlank() } ?: "Notes"

    fun list(dir: DocumentFile): List<VaultEntry> {
        val files = try {
            dir.listFiles()
        } catch (_: Exception) {
            emptyArray()
        }
        val entries = ArrayList<VaultEntry>(files.size)
        for (f in files) {
            val name = f.name ?: continue
            if (name.startsWith(".")) continue
            if (f.isDirectory) {
                entries.add(VaultEntry(f, name, true, f.lastModified(), 0L))
            } else {
                val mime = f.type
                if (mime == "application/pdf" || name.lowercase(Locale.US).endsWith(".pdf")) {
                    entries.add(VaultEntry(f, name, false, f.lastModified(), f.length()))
                }
            }
        }
        entries.sortWith(
            compareBy<VaultEntry> { !it.isFolder }
                .thenByDescending { it.modified }
                .thenBy { it.name.lowercase(Locale.US) }
        )
        return entries
    }

    fun createEndlessNote(dir: DocumentFile): DocumentFile? {
        val base = "Note " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date())
        val existing = try {
            dir.listFiles().mapNotNull { it.name }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        var name = "$base.pdf"
        var n = 2
        while (existing.contains(name)) {
            name = "$base ($n).pdf"
            n++
        }
        return try {
            dir.createFile("application/pdf", name)
        } catch (_: Exception) {
            null
        }
    }

    fun createFolder(dir: DocumentFile, name: String): DocumentFile? {
        val clean = name.trim().ifBlank { return null }
        return try {
            dir.createDirectory(clean)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Copies an external PDF (for example one picked from Downloads) into [dir]. Returns the new
     * document, with a numeric suffix added when a file with the same name already exists.
     */
    fun importPdf(dir: DocumentFile, source: Uri): ImportResult {
        val rawName = resolveDisplayName(source) ?: "Imported.pdf"
        val cleaned = rawName.substringAfterLast('/').substringAfterLast('\\').trim().trimStart('.')
        val baseName = when {
            cleaned.isEmpty() -> "Imported.pdf"
            cleaned.lowercase(Locale.US).endsWith(".pdf") -> cleaned
            else -> "$cleaned.pdf"
        }
        val existing = try {
            dir.listFiles().mapNotNull { it.name?.lowercase(Locale.US) }.toMutableSet()
        } catch (_: Exception) {
            mutableSetOf()
        }
        var name = baseName
        if (existing.contains(name.lowercase(Locale.US))) {
            val stem = name.dropLast(4)
            var n = 2
            while (existing.contains("$stem ($n).pdf".lowercase(Locale.US))) n++
            name = "$stem ($n).pdf"
        }

        var dest: DocumentFile? = null
        try {
            val input = context.contentResolver.openInputStream(source)
                ?: return ImportResult(error = "Could not read the selected file")
            input.use { raw ->
                val buffered = if (raw is BufferedInputStream) raw else BufferedInputStream(raw)
                buffered.mark(1025)
                val head = ByteArray(1024)
                val read = buffered.read(head)
                buffered.reset()
                val header = if (read > 0) String(head, 0, read, Charsets.ISO_8859_1) else ""
                if (!header.contains("%PDF-")) {
                    return ImportResult(error = "That file isn't a PDF")
                }
                // Pass the name without its extension: some providers append ".pdf" from the
                // MIME type automatically (and would otherwise create "name.pdf.pdf").
                dest = dir.createFile("application/pdf", name.dropLast(4))
                    ?: return ImportResult(error = "Could not create \"$name\" in this folder")
                if (!dest!!.name.orEmpty().lowercase(Locale.US).endsWith(".pdf")) {
                    runCatching { dest?.renameTo(name) }
                }
                val output = context.contentResolver.openOutputStream(dest!!.uri, "wt")
                    ?: run {
                        dest?.delete()
                        return ImportResult(error = "Could not write to this folder")
                    }
                output.use { out -> buffered.copyTo(out, 64 * 1024) }
            }
            val created = dest ?: return ImportResult(error = "Could not import PDF")
            return ImportResult(file = created, name = created.name ?: name)
        } catch (e: Exception) {
            runCatching { dest?.delete() }
            return ImportResult(error = e.message ?: "Could not import PDF")
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val viaDocument = try {
            DocumentFile.fromSingleUri(context, uri)?.name
        } catch (_: Exception) {
            null
        }
        if (!viaDocument.isNullOrBlank()) return viaDocument
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment
    }

    /**
     * Renames a note or folder inside the current directory. Returns an error message, or null
     * on success. PDF notes get ".pdf" appended when the new name does not end with it.
     */
    fun rename(entry: VaultEntry, newNameInput: String, siblings: List<VaultEntry>): String? {
        var newName = newNameInput.trim()
        if (newName.isEmpty()) return "Name can't be empty"
        if (newName.startsWith(".")) return "Name can't start with a dot"
        if (newName.contains('/') || newName.contains('\\')) return "Name can't contain slashes"
        if (!entry.isFolder && !newName.lowercase(Locale.US).endsWith(".pdf")) {
            newName += ".pdf"
        }
        if (newName == entry.name) return null
        if (siblings.any { it.file.uri != entry.file.uri && it.name.equals(newName, ignoreCase = true) }) {
            return "Something named \"$newName\" already exists here"
        }
        val ok = try {
            entry.file.renameTo(newName)
        } catch (_: Exception) {
            false
        }
        return if (ok) null else "Could not rename \"${entry.name}\""
    }

    /** Permanently deletes a note. Returns an error message, or null on success. */
    fun delete(entry: VaultEntry): String? {
        if (entry.isFolder) return "Folders can't be deleted here yet"
        val ok = try {
            entry.file.delete()
        } catch (_: Exception) {
            false
        }
        return if (ok) null else "Could not delete \"${entry.name}\""
    }

    /** All subfolders of the vault (including the root), except [excludeDir]. */
    fun listFolderOptions(root: DocumentFile, rootLabel: String, excludeDir: DocumentFile): List<FolderOption> {
        val out = ArrayList<FolderOption>()
        fun walk(dir: DocumentFile, label: String, depth: Int) {
            if (dir.uri != excludeDir.uri) out.add(FolderOption(dir, label))
            if (depth >= 8) return
            val children = try {
                dir.listFiles()
            } catch (_: Exception) {
                return
            }
            children.filter { it.isDirectory }
                .sortedBy { (it.name ?: "").lowercase(Locale.US) }
                .forEach { child ->
                    val name = child.name ?: return@forEach
                    if (!name.startsWith(".")) walk(child, "$label / $name", depth + 1)
                }
        }
        walk(root, rootLabel, 0)
        return out
    }

    /**
     * Moves a file from [sourceParent] into [targetDir]. Uses the provider's native move when
     * available and falls back to copy + delete. Returns an error message, or null on success.
     */
    fun moveFile(entry: VaultEntry, sourceParent: DocumentFile, targetDir: DocumentFile): String? {
        if (entry.isFolder) return "Folders can't be moved yet"
        val name = entry.name
        if (sourceParent.uri == targetDir.uri) return "The file is already in that folder"
        val existing = try {
            targetDir.listFiles()
        } catch (_: Exception) {
            emptyArray()
        }
        if (existing.any { it.name.equals(name, ignoreCase = true) }) {
            return "\"$name\" already exists in that folder"
        }

        // 1) Ask the document provider to move the document (cheap, instant).
        val nativeMoved = try {
            DocumentsContract.moveDocument(context.contentResolver, entry.file.uri, sourceParent.uri, targetDir.uri) != null
        } catch (_: Exception) {
            false
        }
        if (nativeMoved) return null

        // 2) Fallback for providers without move support: copy bytes, then delete the original.
        var dest: DocumentFile? = null
        try {
            dest = targetDir.createFile(entry.file.type ?: "application/pdf", name)
                ?: return "Could not create \"$name\" in that folder"
            val input = context.contentResolver.openInputStream(entry.file.uri)
                ?: run {
                    dest.delete()
                    return "Could not read \"$name\""
                }
            val output = context.contentResolver.openOutputStream(dest.uri, "wt")
                ?: run {
                    input.close()
                    dest.delete()
                    return "Could not write to that folder"
                }
            input.use { i -> output.use { o -> i.copyTo(o, 64 * 1024) } }
            val deleted = entry.file.delete()
            if (!deleted) {
                dest.delete()
                return "Copied \"$name\", but could not remove the original file"
            }
            return null
        } catch (e: Exception) {
            runCatching { dest?.delete() }
            return e.message ?: "Could not move \"$name\""
        }
    }

    companion object {
        private const val PREFS = "zumi_vault"
        private const val KEY_URI = "tree_uri"
    }
}
