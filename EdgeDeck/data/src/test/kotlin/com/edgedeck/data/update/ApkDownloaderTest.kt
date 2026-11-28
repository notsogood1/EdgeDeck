package com.edgedeck.data.update

import com.edgedeck.domain.ChecksumSource
import com.edgedeck.domain.ExpectedChecksum
import com.edgedeck.domain.ReleaseAsset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkDownloaderTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun rangeResponses() {
        assertEquals(RangeOutcome.APPEND, ResumeRules.interpret(100, 206, "bytes 100-999/1000", 1000))
        assertEquals(RangeOutcome.RETRY_FROM_ZERO, ResumeRules.interpret(100, 206, "bytes 0-999/1000", 1000))
        assertEquals(RangeOutcome.RESTART, ResumeRules.interpret(100, 200, null, 1000))
        assertEquals(RangeOutcome.RESTART, ResumeRules.interpret(0, 200, null, 1000))
        assertEquals(RangeOutcome.ALREADY_COMPLETE, ResumeRules.interpret(1000, 416, "bytes */1000", 1000))
        assertEquals(RangeOutcome.RETRY_FROM_ZERO, ResumeRules.interpret(1200, 416, "bytes */1000", 1000))
    }

    @Test fun sha256OfFile() {
        val f = tmp.newFile("x.bin").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.ofFile(f))
        assertEquals(Sha256.ofFile(f), Sha256.of("abc".toByteArray()))
    }

    @Test fun deleteOthersKeepsCurrentFileAndPart() {
        val dir = tmp.newFolder("updates")
        listOf("keep.apk", "keep.apk.part", "old.apk", "old.apk.part").forEach { java.io.File(dir, it).writeText("x") }
        ApkDownloader(dir, "EdgeDeck/test").deleteOthers("keep.apk")
        assertEquals(setOf("keep.apk", "keep.apk.part"), dir.list()!!.toSet())
    }

    @Test fun contentAddressedFileName() {
        val asset = ReleaseAsset(1, "EdgeDeck v0.3.0.apk", 1, "https://example.invalid", null, "uploaded", null)
        val checksum = ExpectedChecksum("ABCDEF0123456789" + "0".repeat(48), ChecksumSource.ASSET_DIGEST)
        assertEquals("abcdef012345-EdgeDeckv0.3.0.apk", UpdateManager.fileNameFor(asset, checksum))
    }
}
