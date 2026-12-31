package com.zumi.notes.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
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

    companion object {
        private const val PREFS = "zumi_vault"
        private const val KEY_URI = "tree_uri"
    }
}
