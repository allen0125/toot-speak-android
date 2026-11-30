package com.allen0125.tootspeak.importing

import com.allen0125.tootspeak.model.AlignmentMethod
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonJson
import com.allen0125.tootspeak.model.LessonSentence
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class CoursePackTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The sample pack made by the iOS toolchain, bundled in the app's assets. */
    private val samplePack = File("src/main/assets/sample/TootSpeak-Sample.tootpack")

    @Test
    fun readsThePackWrittenForIOS() {
        val contents = samplePack.inputStream().use { CoursePack.read(it, tmp.newFolder("sample")) }
        assertEquals("tootspeak-coursepack", contents.manifest.format)
        assertEquals("街角英语", contents.manifest.collection.name)
        val lesson = contents.entries.single().lesson
        assertEquals("A Rainy Morning", lesson.title)
        assertEquals(5, lesson.sentences.size)
        assertEquals(AlignmentMethod.LRC, lesson.alignment?.method)
        assertNotNull(lesson.sentences.first().notes)
        assertEquals(6, lesson.collocations.size)
        assertTrue(contents.entries.single().audioFile.length() > 500_000)
    }

    @Test
    fun lessonJsonKeepsEveryKeySwiftRequires() {
        val contents = samplePack.inputStream().use { CoursePack.read(it, tmp.newFolder("sample")) }
        val lesson = contents.entries.single().lesson
        val encoded = LessonJson.parseToJsonElement(LessonJson.encodeToString(Lesson.serializer(), lesson)).jsonObject
        // Swift's synthesized Decodable fails on missing non-optional keys, even those with defaults
        for (key in listOf("id", "collectionID", "order", "title", "subtitle", "duration", "wordCount", "nativeWPM",
            "audioFilename", "sentences", "keyExpressions", "collocations", "retellingAnchors", "createdAt")) {
            assertTrue("missing $key", encoded.containsKey(key))
        }
        val sentence = encoded["sentences"]!!.jsonArray.first().jsonObject
        for (key in listOf("id", "index", "startTime", "endTime", "text", "isPreamble", "liaisonHints")) {
            assertTrue("missing sentence.$key", sentence.containsKey(key))
        }
        assertTrue((encoded["alignment"] as JsonObject).containsKey("date"))
        // Nil optionals are omitted, as Swift's encoder does
        assertFalse(sentence.containsKey("grammarNote"))
        // And the round trip is lossless
        assertEquals(lesson, LessonJson.decodeFromString(Lesson.serializer(), LessonJson.encodeToString(Lesson.serializer(), lesson)))
    }

    @Test
    fun writesAndReadsBackAPack() {
        val audio = tmp.newFile("audio.mp3").apply { writeBytes(ByteArray(1500) { it.toByte() }) }
        val lesson = Lesson(
            id = "lesson-1", collectionID = "c1", order = 1, title = "Test", audioFilename = "audio.mp3",
            sentences = listOf(LessonSentence("lesson-1-s0", 0, 0.0, 2.0, "Hello there.")),
        )
        val manifest = CoursePack.Manifest(CoursePack.FORMAT_NAME, CoursePack.CURRENT_VERSION, "test", null, CoursePack.CollectionInfo("c1", "Collection"), listOf("lesson-1"))
        val out = ByteArrayOutputStream()
        CoursePack.write(manifest, listOf(CoursePack.Source("lesson-1", LessonJson.encodeToString(Lesson.serializer(), lesson).toByteArray(), audio, "audio.mp3")), out)
        assertEquals(0, out.size() % 512)

        val read = CoursePack.read(ByteArrayInputStream(out.toByteArray()), tmp.newFolder("read"))
        assertEquals(lesson, read.entries.single().lesson)
        assertTrue(audio.readBytes().contentEquals(read.entries.single().audioFile.readBytes()))
    }

    @Test
    fun rejectsUnsafePaths() {
        assertTrue(CoursePack.isAllowedPath("lessons/ABC-1_x.y/lesson.json"))
        assertTrue(CoursePack.isAllowedPath("lessons/abc/audio.m4a"))
        assertFalse(CoursePack.isAllowedPath("lessons/../lesson.json"))
        assertFalse(CoursePack.isAllowedPath("lessons/abc/../../evil"))
        assertFalse(CoursePack.isAllowedPath("lessons/abc/script.sh"))
        assertFalse(CoursePack.isSafeComponent(".."))
        assertFalse(CoursePack.isSafeComponent("课程"))
    }

    @Test
    fun longPathsUseTheUstarPrefix() {
        val longID = "x".repeat(120)
        val header = TarWriter.header("lessons/$longID/lesson.json", 10)
        assertEquals(512, header.size)
        val prefix = String(header, 345, 155).trimEnd('\u0000')
        assertEquals("lessons/$longID", prefix)
    }

    @Test(expected = CoursePack.PackException::class)
    fun garbageIsNotAPack() {
        CoursePack.read(ByteArrayInputStream(ByteArray(2048) { 7 }), tmp.newFolder("junk"))
    }
}
