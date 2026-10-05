@file:Suppress("MagicNumber", "TooManyFunctions")

package org.fossify.voicerecorder.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Unit tests for the MP3 header parser (continue-recording feature doc §5.4 / §7.1).
 * The `// Txx` comments are the case IDs of the doc table.
 */
class Mp3StreamInfoTest {

    private companion object {
        val MONO_44K_128K = intArrayOf(0xFF, 0xFB, 0x90, 0xC0) // frame length 417
        val STEREO_44K_128K = intArrayOf(0xFF, 0xFB, 0x90, 0x40) // joint stereo, frame length 417
        val MONO_22K_64K = intArrayOf(0xFF, 0xF3, 0x80, 0xC0) // MPEG-2, frame length 208
        val MONO_11K_32K = intArrayOf(0xFF, 0xE3, 0x40, 0xC0) // MPEG-2.5, frame length 208
        val MONO_48K_96K = intArrayOf(0xFF, 0xFB, 0x74, 0xC0) // app defaults, frame length 288

        val INFO_44K_128K = Mp3StreamInfo(44100, 128000, 1)
        val INFO_48K_96K = Mp3StreamInfo(48000, 96000, 1)
    }

    private fun IntArray.toBytes() = ByteArray(size) { this[it].toByte() }

    private fun bytes(vararg values: Int) = values.toBytes()

    private fun zeros(count: Int) = ByteArray(count)

    /** [count] frames of [frameLength] bytes each: 4 header bytes + zero payload. */
    private fun frames(header: IntArray, frameLength: Int, count: Int): ByteArray {
        val frame = ByteArray(frameLength)
        header.forEachIndexed { i, b -> frame[i] = b.toByte() }
        return ByteArray(frameLength * count) { frame[it % frameLength] }
    }

    /** ID3v2.4 header, 10 bytes. Body size = (sizeHigh shl 7) or sizeLow (both below 0x80). */
    private fun id3Header(sizeHigh: Int, sizeLow: Int, flags: Int = 0) =
        bytes(0x49, 0x44, 0x33, 0x04, 0x00, flags, 0x00, 0x00, sizeHigh, sizeLow)

    /** ID3v2 tag with a 1000-byte body followed by 3 frames at 48 kHz / 96 kbps. */
    private fun taggedStream() = id3Header(0x07, 0x68) + zeros(1000) + frames(MONO_48K_96K, 288, 3)

    private fun parse(data: ByteArray) = parseMp3StreamInfo(data, data.size)

    /** No mark support, one byte per read(): exercises BufferedInputStream wrapping and partial reads. */
    private class SlowStream(data: ByteArray) : InputStream() {
        private val source = ByteArrayInputStream(data)

        override fun read() = source.read()

        override fun read(b: ByteArray, off: Int, len: Int) = if (len == 0) 0 else source.read(b, off, 1)
    }

    // T01
    @Test
    fun mpeg1Mono44k128kIsParsed() {
        val info = parse(frames(MONO_44K_128K, 417, 3))
        assertEquals(INFO_44K_128K, info)
        assertTrue(info?.isContinuable == true)
    }

    // T02
    @Test
    fun jointStereoIsParsedButNotContinuable() {
        val info = parse(frames(STEREO_44K_128K, 417, 3))
        assertEquals(Mp3StreamInfo(44100, 128000, 2), info)
        assertFalse(info?.isContinuable ?: true)
    }

    // T03
    @Test
    fun mpeg2Mono22k64kIsParsed() {
        assertEquals(Mp3StreamInfo(22050, 64000, 1), parse(frames(MONO_22K_64K, 208, 3)))
    }

    // T04
    @Test
    fun mpeg25Mono11k32kIsParsed() {
        assertEquals(Mp3StreamInfo(11025, 32000, 1), parse(frames(MONO_11K_32K, 208, 3)))
    }

    // T05
    @Test
    fun appDefaultMono48k96kIsParsed() {
        assertEquals(INFO_48K_96K, parse(frames(MONO_48K_96K, 288, 3)))
    }

    // T06
    @Test
    fun layerIiAndLayerIAreRejected() {
        assertNull(parse(bytes(0xFF, 0xFD, 0x90, 0xC0) + zeros(600))) // Layer II
        assertNull(parse(bytes(0xFF, 0xFF, 0x90, 0xC0) + zeros(600))) // Layer I
    }

    // T07
    @Test
    fun reservedVersionIsRejected() {
        assertNull(parse(bytes(0xFF, 0xEB, 0x90, 0xC0) + zeros(600)))
    }

    // T08
    @Test
    fun invalidBitrateIndicesAreRejected() {
        assertNull(parse(bytes(0xFF, 0xFB, 0xF0, 0xC0) + zeros(600))) // index 15
        assertNull(parse(bytes(0xFF, 0xFB, 0x00, 0xC0) + zeros(600))) // index 0, free format
    }

    // T09
    @Test
    fun invalidSampleRateIndexIsRejected() {
        assertNull(parse(bytes(0xFF, 0xFB, 0x9C, 0xC0) + zeros(600)))
    }

    // T10
    @Test
    fun leadingGarbageIsSkipped() {
        assertEquals(INFO_48K_96K, parse(zeros(3) + frames(MONO_48K_96K, 288, 3)))
    }

    // T11
    @Test
    fun falseSyncWithoutMatchingSuccessorIsSkipped() {
        val data = MONO_48K_96K.toBytes() + zeros(100) + bytes(0x12, 0x34, 0x56) + zeros(400) +
            frames(MONO_44K_128K, 417, 3)
        assertEquals(INFO_44K_128K, parse(data))
    }

    // T11b
    @Test
    fun leadingFrameWithDifferentSampleRateThanSuccessorIsSkipped() {
        val data = MONO_48K_96K.toBytes() + zeros(284) +
            (MONO_44K_128K.toBytes() + zeros(413)) + (MONO_44K_128K.toBytes() + zeros(413))
        assertEquals(INFO_44K_128K, parse(data))
    }

    // T12
    @Test
    fun singleFrameWithoutSuccessorIsAccepted() {
        assertEquals(INFO_48K_96K, parse(frames(MONO_48K_96K, 288, 1)))
    }

    // T13
    @Test
    fun bufferShorterThanFrameHeaderIsRejected() {
        assertNull(parse(bytes(0xFF, 0xFB)))
    }

    // T14
    @Test
    fun id3v2LengthWithoutFooter() {
        assertEquals(267, id3v2TagLength(id3Header(0x02, 0x01), 10))
    }

    // T15
    @Test
    fun id3v2LengthWithFooter() {
        assertEquals(277, id3v2TagLength(id3Header(0x02, 0x01, flags = 0x10), 10))
    }

    // T16
    @Test
    fun frameHeaderIsNotAnId3Tag() {
        assertEquals(0, id3v2TagLength(MONO_48K_96K.toBytes() + zeros(6), 10))
    }

    // T17
    @Test
    fun truncatedId3HeaderIsNotATag() {
        assertEquals(0, id3v2TagLength(bytes(0x49, 0x44, 0x33), 3))
    }

    // T18
    @Test
    fun readSkipsId3v2TagThenParsesFrames() {
        assertEquals(INFO_48K_96K, readMp3StreamInfo(ByteArrayInputStream(taggedStream())))
    }

    // T19
    @Test
    fun readReturnsNullWhenTagIsTruncated() {
        assertNull(readMp3StreamInfo(ByteArrayInputStream(taggedStream().copyOf(500))))
    }

    // T20
    @Test
    fun readParsesStreamWithoutTag() {
        assertEquals(INFO_44K_128K, readMp3StreamInfo(ByteArrayInputStream(frames(MONO_44K_128K, 417, 3))))
    }

    // T21
    @Test
    fun readHandlesNonMarkableSlowStream() {
        assertEquals(INFO_44K_128K, readMp3StreamInfo(SlowStream(frames(MONO_44K_128K, 417, 3))))
    }

    // T23
    @Test
    fun readSkipsTagOnNonMarkableSlowStream() {
        assertEquals(INFO_48K_96K, readMp3StreamInfo(SlowStream(taggedStream())))
    }

    // T24
    @Test
    fun readReturnsNullForTruncatedTagOnSlowStream() {
        assertNull(readMp3StreamInfo(SlowStream(taggedStream().copyOf(500))))
    }

    // T25
    @Test
    fun readHandlesTagWithEmptyBody() {
        val data = id3Header(0x00, 0x00) + frames(MONO_48K_96K, 288, 3)
        assertEquals(INFO_48K_96K, readMp3StreamInfo(ByteArrayInputStream(data)))
    }

    // T26
    @Test
    fun readReturnsNullForEmptyStream() {
        assertNull(readMp3StreamInfo(ByteArrayInputStream(ByteArray(0))))
    }

    // T27
    @Test
    fun frameBeyondScanWindowIsNotFound() {
        val data = zeros(5000) + frames(MONO_48K_96K, 288, 3)
        assertNull(readMp3StreamInfo(ByteArrayInputStream(data)))
    }

    // T28 (addition to rev 2: full frames, so the layer check is not masked by the successor check)
    @Test
    fun layerIiAndLayerIFramesAreRejected() {
        assertNull(parse(frames(intArrayOf(0xFF, 0xFD, 0x90, 0xC0), 417, 3))) // Layer II
        assertNull(parse(frames(intArrayOf(0xFF, 0xFF, 0x90, 0xC0), 417, 3))) // Layer I
    }

    // T29 (addition): MPEG-2 frame length = 72 * bitrate / sampleRate, not 144
    @Test
    fun mpeg2FrameLengthUsesHalfCoefficient() {
        val data = frames(MONO_22K_64K, 208, 2) + frames(MONO_44K_128K, 417, 3)
        assertEquals(Mp3StreamInfo(22050, 64000, 1), parse(data))
    }

    // T30 (addition): padding bit adds one byte to the frame length
    @Test
    fun paddingBitExtendsFrameLength() {
        // 418-byte padded frame (44.1 kHz / 128 kbps), then 365-byte frames (44.1 kHz / 112 kbps)
        val data = frames(intArrayOf(0xFF, 0xFB, 0x92, 0xC0), 418, 1) +
            frames(intArrayOf(0xFF, 0xFB, 0x80, 0xC0), 365, 3)
        assertEquals(INFO_44K_128K, parse(data))
    }

    // T31 (addition): without a tag the stream is rewound, the first frame header is not consumed
    @Test
    fun readKeepsFirstFrameOfSingleFrameStreamWithoutTag() {
        val data = frames(MONO_48K_96K, 288, 1)
        assertEquals(INFO_48K_96K, readMp3StreamInfo(ByteArrayInputStream(data)))
        assertEquals(INFO_48K_96K, readMp3StreamInfo(SlowStream(data)))
    }

    // T32 (addition): frames inside the ID3v2 body must be skipped, not scanned
    @Test
    fun readSkipsTagBodyContainingFramesOfOtherRate() {
        // body = 3 * 417 = 1251 bytes = synchsafe 0x09 0x63
        val data = id3Header(0x09, 0x63) + frames(MONO_44K_128K, 417, 3) + frames(MONO_48K_96K, 288, 3)
        assertEquals(INFO_48K_96K, readMp3StreamInfo(ByteArrayInputStream(data)))
        assertEquals(INFO_48K_96K, readMp3StreamInfo(SlowStream(data)))
    }

    // T33 (addition): tag body longer than the scan window
    @Test
    fun readSkipsTagLongerThanScanWindow() {
        // body = 5000 bytes = synchsafe 0x27 0x08
        val data = id3Header(0x27, 0x08) + zeros(5000) + frames(MONO_48K_96K, 288, 3)
        assertEquals(INFO_48K_96K, readMp3StreamInfo(ByteArrayInputStream(data)))
        assertEquals(INFO_48K_96K, readMp3StreamInfo(SlowStream(data)))
    }
}
