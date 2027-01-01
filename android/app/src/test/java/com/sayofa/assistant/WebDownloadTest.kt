package com.sayofa.assistant

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

/**
 * A download is a promise that a file exists on the phone. These cases pin the parts that used to be a promise only:
 * the name cannot escape the folder, a second file does not replace the first, a download that failed or came back
 * empty leaves nothing behind, and a page cannot fill the phone.
 */
class WebDownloadTest {

    private lateinit var server: HttpServer
    private lateinit var dir: File
    private var port = 0

    @Before fun start() {
        dir = Files.createTempDirectory("sayofa-dl").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port
        server.createContext("/file.pdf") { ex ->
            val bytes = "PDF-ish bytes".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/pdf")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/missing.pdf") { ex ->
            ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        server.createContext("/empty.pdf") { ex ->
            ex.sendResponseHeaders(200, 0)
            ex.close()
        }
        server.createContext("/big.bin") { ex ->
            val bytes = ByteArray(64 * 1024) { 7 }
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                repeat(8) { out.write(bytes) }
            }
        }
        server.executor = null
        server.start()
    }

    @After fun stop() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun url(path: String) = "http://127.0.0.1:$port$path"

    @Test fun aNameThatLooksLikeAPathCannotEscapeTheFolder() {
        assertEquals("passwd", WebDownload.safeName("../../etc/passwd"))
        assertEquals("y.pdf", WebDownload.safeName("C:\\Users\\x\\y.pdf"))
        assertEquals("file.pdf", WebDownload.safeName("file.pdf"))
        assertEquals("download", WebDownload.safeName(""))
        assertEquals("download", WebDownload.safeName(".."))
        assertFalse(WebDownload.safeName("a?b*c.pdf").contains("?"))
    }

    @Test fun aLongNameIsCutAndStillKeepsItsEnding() {
        val long = "x".repeat(200) + ".pdf"
        val safe = WebDownload.safeName(long)
        assertTrue(safe.length <= 80)
        assertTrue(safe.endsWith(".pdf"))
    }

    @Test fun aSecondFileWithTheSameNameDoesNotReplaceTheFirst() {
        assertEquals(File(dir, "invoice.pdf"), WebDownload.freeName(dir, "invoice.pdf"))
        File(dir, "invoice.pdf").writeText("first")
        assertEquals(File(dir, "invoice (2).pdf"), WebDownload.freeName(dir, "invoice.pdf"))
        File(dir, "invoice (2).pdf").writeText("second")
        assertEquals(File(dir, "invoice (3).pdf"), WebDownload.freeName(dir, "invoice.pdf"))
        File(dir, "notes").writeText("first")
        assertEquals(File(dir, "notes (2)"), WebDownload.freeName(dir, "notes"))
    }

    @Test fun whatArrivedIsJudgedBeforeItIsCalledAFile() {
        assertEquals("empty", WebDownload.problem(0))
        assertEquals("empty", WebDownload.problem(-1))
        assertNull(WebDownload.problem(1))
        assertNull(WebDownload.problem(WebDownload.MAX_BYTES))
        assertEquals("too big", WebDownload.problem(WebDownload.MAX_BYTES + 1))
    }

    @Test fun aSizeIsReadTheWayAPersonReadsIt() {
        assertEquals("820 B", WebDownload.human(820))
        assertEquals("12.4 KB", WebDownload.human(12_698))
        assertEquals("3.1 MB", WebDownload.human(3_250_000))
    }

    @Test fun aRealFileIsSavedAndNothingIsLeftBehind() {
        val target = File(dir, "file.pdf")
        val size = WebDownload.fetch(url("/file.pdf"), target)
        assertEquals("PDF-ish bytes".toByteArray().size.toLong(), size)
        assertEquals("PDF-ish bytes", target.readText())
        assertFalse(File(dir, "file.pdf.part").exists())
    }

    @Test fun aRefusedDownloadSavesNoFileAtAll() {
        val target = File(dir, "missing.pdf")
        val failed = runCatching { WebDownload.fetch(url("/missing.pdf"), target) }
        assertTrue(failed.isFailure)
        assertFalse(target.exists())
        assertFalse(File(dir, "missing.pdf.part").exists())
    }

    @Test fun anEmptyDownloadIsNotCalledASavedFile() {
        val target = File(dir, "empty.pdf")
        val failed = runCatching { WebDownload.fetch(url("/empty.pdf"), target) }
        assertTrue(failed.isFailure)
        assertFalse(target.exists())
    }

    @Test fun aPageCannotFillThePhone() {
        val target = File(dir, "big.bin")
        val failed = runCatching { WebDownload.fetch(url("/big.bin"), target, max = 100_000) }
        assertTrue(failed.isFailure)
        assertEquals("too big", failed.exceptionOrNull()?.message)
        assertFalse(target.exists())
        assertFalse(File(dir, "big.bin.part").exists())
    }
}
