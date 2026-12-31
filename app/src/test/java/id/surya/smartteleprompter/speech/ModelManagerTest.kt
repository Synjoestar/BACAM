package id.surya.smartteleprompter.speech

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModelManagerTest {
    private val abc = ModelFile("fixture", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    private val manager = ModelManager(listOf(abc))

    @Test fun checksAllFilesAndRetriesAfterReadFailure() {
        val pair = ModelManager(listOf(abc, abc.copy(name = "second")))
        assertEquals(ModelCheck.Missing("second"), pair.verify {
            if (it == "second") throw FileNotFoundException()
            "abc".byteInputStream()
        })
        assertEquals(ModelCheck.Unreadable("fixture"), pair.verify { throw IOException() })
        assertEquals(ModelCheck.Verified, pair.verify { "abc".byteInputStream() })
    }

    @Test fun rejectsWrongContentTruncationAndTrailingBytes() {
        for (data in listOf("abd", "ab", "abcd", "")) {
            assertEquals(ModelCheck.Damaged("fixture"), manager.verify { data.byteInputStream() })
        }
    }

    @Test fun stagedModelIsVerifiedBeforeItBecomesVisible() {
        val root = java.nio.file.Files.createTempDirectory("model-test").toFile()
        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                manager.installMissing(root) { "bad".byteInputStream() }
            }
            assertEquals(0, root.listFiles()!!.size)
            manager.installMissing(root) { "abc".byteInputStream() }
            manager.installMissing(root) { error("should reuse existing file") }
            assertEquals(ModelCheck.Verified, manager.verify { root.resolve(it).inputStream() })
            root.resolve("fixture").writeText("abd")
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                manager.installMissing(root) { error("should preserve damaged file") }
            }
        } finally {
            root.resolve("fixture").delete()
            root.delete()
        }
    }

    @Test fun verifiesLocalEnglishModelWhenStaged() {
        val root = File("../build/zipformer-en")
        assumeTrue(root.isDirectory)
        assertEquals(ModelCheck.Verified, ModelManager().verify { File(root, it).inputStream() })
    }
}
