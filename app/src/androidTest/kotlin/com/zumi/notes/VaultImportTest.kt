package com.zumi.notes

import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zumi.notes.vault.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VaultImportTest {

    @Test
    fun importPdfCopiesFileRenamesCollisionsAndRejectsNonPdf() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val base = File(ctx.cacheDir, "vault-import-${System.nanoTime()}").apply { mkdirs() }
        val target = DocumentFile.fromFile(base)
        val vault = VaultStore(ctx)
        try {
            val sourceName = "download-${System.nanoTime()}.pdf"
            val source = File(ctx.cacheDir, sourceName)
            val pdfBytes = "%PDF-1.4\n% test content\n".toByteArray()
            source.writeBytes(pdfBytes)

            val first = vault.importPdf(target, Uri.fromFile(source))
            assertNull(first.error)
            assertNotNull(first.file)
            assertEquals(sourceName, first.name)
            val copied = File(base, sourceName)
            assertTrue(copied.exists())
            assertTrue(pdfBytes.contentEquals(copied.readBytes()))

            val second = vault.importPdf(target, Uri.fromFile(source))
            assertNull(second.error)
            assertNotNull(second.file)
            val expectedSecond = sourceName.removeSuffix(".pdf") + " (2).pdf"
            assertEquals(expectedSecond, second.name)
            assertTrue(File(base, expectedSecond).exists())

            val bad = File(ctx.cacheDir, "not-a-pdf-${System.nanoTime()}.pdf")
            bad.writeText("plain text")
            val rejected = vault.importPdf(target, Uri.fromFile(bad))
            assertNull(rejected.file)
            assertNotNull(rejected.error)
        } finally {
            base.deleteRecursively()
        }
    }
}
