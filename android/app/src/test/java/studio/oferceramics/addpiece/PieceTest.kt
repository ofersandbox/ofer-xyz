package studio.oferceramics.addpiece

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class PieceTest {
    private val draft = PieceDraft(
        title = "Speckled Vase: Green Wave",
        description = "A tall speckled vase with a green wave.\n\nGreat for dried flowers.",
        category = "vases", shipping = "medium", price = "55.00",
        height = "7.50", width = "4", mouth = "", weight = "", glaze = "Speckled green", clay = "",
        date = LocalDate.of(2026, 12, 7),
    )

    @Test fun slugs() {
        assertEquals("speckled-vase-green-wave", PieceWriter.slugify("Speckled Vase: Green Wave!"))
        assertEquals("piece", PieceWriter.slugify("✨"))
    }

    @Test fun frontMatterMatchesSiteFormat() {
        val f = PieceWriter.build(draft, "2026-12-07-speckled-vase-green-wave", 2)
        val expected = """
            ---
            title: "Speckled Vase: Green Wave"
            images:
              - ../../assets/pieces/2026-12-07-speckled-vase-green-wave-1.jpg
              - ../../assets/pieces/2026-12-07-speckled-vase-green-wave-2.jpg
            price: 55
            status: available
            category: vases
            shipping: medium
            date: 2026-12-07
            height: 7.5
            width: 4
            glaze: Speckled green
            ---
            A tall speckled vase with a green wave.

            Great for dried flowers.

        """.trimIndent()
        assertEquals(expected, f.markdown)
        assertEquals("src/content/pieces/2026-12-07-speckled-vase-green-wave.md", f.markdownPath)
        assertEquals("src/assets/pieces/2026-12-07-speckled-vase-green-wave-2.jpg", f.photoPaths[1])
    }

    @Test fun yamlQuoting() {
        assertEquals("Blue vase", PieceWriter.yamlString("Blue vase"))
        assertEquals("\"Yes\"", PieceWriter.yamlString("Yes"))
        assertEquals("\"#1 \\\"best\\\" bowl\"", PieceWriter.yamlString("#1 \"best\" bowl"))
    }

    @Test fun validation() {
        assertEquals(listOf("Add at least one shop photo (the measuring photo isn't published).", "Give the piece a title.", "Pick a category.", "Enter a price (in dollars)."),
            PieceWriter.problems(PieceDraft(), 0))
        assertTrue(PieceWriter.problems(draft, 1).isEmpty())
        assertEquals(listOf("Height must be a number, like 4.5."), PieceWriter.problems(draft.copy(height = "tall"), 1))
    }

    @Test fun parsesClaudeAnswer() {
        val s = PotAnalyzer.parse("""{"title":"Small Snowy Bowl","description":"A small bowl.","category":"bowls",
            "shipping":"medium","height_in":3.4,"width_in":null,"mouth_in":5.3,"glaze":null,
            "scale_reference":"credit card","size_confidence":"medium"}""")
        assertEquals("Small Snowy Bowl", s.title)
        assertEquals(3.5, s.height!!, 0.0)
        assertEquals(5.25, s.mouth!!, 0.0)
        assertNull(s.width)
        assertNull(s.glaze)
        assertEquals("credit card", s.scaleReference)
        // Unknown category falls back safely
        assertEquals("other", PotAnalyzer.parse("""{"title":"x","category":"teapots"}""").category)
    }

    @Test fun tellsClaudeWhichPhotoIsForMeasuring() {
        val one = PotAnalyzer.describePhotos(measuringCount = 1, shopCount = 2)
        assertTrue(one.startsWith("The first photo is a measuring photo"))
        assertTrue("2 photos are the shop photos" in one)
        val three = PotAnalyzer.describePhotos(3, 1)
        assertTrue(three.startsWith("The first 3 photos are measuring photos"))
        assertTrue("other photo is the shop photo" in three)
        assertFalse("shop photo" in PotAnalyzer.describePhotos(2, 0))
        assertFalse("measuring" in PotAnalyzer.describePhotos(0, 3))
    }

    @Test fun publishesOneCommitAndRetriesWhenBranchMoved() {
        val server = MockWebServer()
        val log = mutableListOf<String>()
        var refUpdates = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                log += "${request.method} $path"
                assertEquals("Bearer t0ken", request.getHeader("Authorization"))
                fun ok(json: String) = MockResponse().setBody(json)
                return when {
                    path.startsWith("/repos/o/r/contents/src/content/pieces") ->
                        ok("""[{"name":"2026-12-07-blue-vase.md"},{"name":"2026-12-07-blue-vase-2.md"}]""")
                    path == "/repos/o/r/git/blobs" -> ok("""{"sha":"blob${log.size}"}""")
                    path == "/repos/o/r/git/ref/heads/main" -> ok("""{"object":{"sha":"head$refUpdates"}}""")
                    path.startsWith("/repos/o/r/git/commits/") -> ok("""{"tree":{"sha":"basetree"}}""")
                    path == "/repos/o/r/git/trees" -> {
                        val body = JSONObject(request.body.readUtf8())
                        assertEquals("basetree", body.getString("base_tree"))
                        assertEquals(2, body.getJSONArray("tree").length())
                        ok("""{"sha":"newtree"}""")
                    }
                    path == "/repos/o/r/git/commits" -> ok("""{"sha":"c1","html_url":"https://github.com/o/r/commit/c1"}""")
                    path == "/repos/o/r/git/refs/heads/main" -> {
                        val body = JSONObject(request.body.readUtf8())
                        assertEquals(false, body.getBoolean("force"))
                        // First attempt: the branch moved under us (422). Second: OK.
                        if (refUpdates++ == 0) MockResponse().setResponseCode(422).setBody("""{"message":"Update is not a fast forward"}""")
                        else ok("{}")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val gh = GitHubPublisher("t0ken", "o/r", "main", server.url("/").toString())
        assertEquals("2026-12-07-blue-vase-3", gh.uniqueSlug("2026-12-07-blue-vase"))
        assertEquals("2026-12-07-red-cup", gh.uniqueSlug("2026-12-07-red-cup"))
        val url = gh.publish(mapOf("a.jpg" to byteArrayOf(1, 2), "b.md" to "hi".toByteArray()), "Add piece: test")
        assertEquals("https://github.com/o/r/commit/c1", url)
        assertEquals(2, log.count { it == "POST /repos/o/r/git/blobs" })      // photos uploaded once
        assertEquals(2, log.count { it == "PATCH /repos/o/r/git/refs/heads/main" })
        server.shutdown()
    }

    /** Writes a sample piece into the site repo when WRITE_SAMPLE=<repo root> and SAMPLE_PHOTO=<jpg> are set (used to check the site builds it). */
    @Test fun writeSampleIntoSite() {
        val root = System.getenv("WRITE_SAMPLE") ?: return
        val photo = System.getenv("SAMPLE_PHOTO") ?: return
        val f = PieceWriter.build(draft.copy(title = "Sample Vase from the App"), "2026-12-07-sample-vase-from-the-app", 1)
        File(root, f.markdownPath).writeText(f.markdown)
        File(photo).copyTo(File(root, f.photoPaths[0]), overwrite = true)
    }
}
