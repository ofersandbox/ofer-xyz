package studio.oferceramics.addpiece

import java.time.LocalDate

// Keep in step with CATEGORIES in src/config.ts and the options in .pages.yml.
val CATEGORIES = listOf(
    "mugs-cups" to "Mugs & Cups",
    "bowls" to "Bowls",
    "plates" to "Plates",
    "vases" to "Vases",
    "planters" to "Planters",
    "other" to "Other",
)

val SHIPPING = listOf(
    "small" to "Small box (mugs, cups, bud vases)",
    "medium" to "Medium box (bowls, plates, planters)",
    "large" to "Large box (big bowls, tall vases)",
)

/** Everything the form collects. Numbers are kept as text while editing. */
data class PieceDraft(
    val title: String = "",
    val description: String = "",
    val category: String = "",
    val shipping: String = "medium",
    val price: String = "",
    val height: String = "",
    val width: String = "",
    val mouth: String = "",
    val weight: String = "",
    val clay: String = "",
    val glaze: String = "",
    val care: String = "",
    val date: LocalDate = LocalDate.now(),
)

/** A finished piece, ready to be written as files in the repository. */
data class PieceFiles(
    val slug: String,                    // e.g. 2026-12-07-blue-speckled-vase
    val markdownPath: String,            // src/content/pieces/<slug>.md
    val markdown: String,
    val photoPaths: List<String>,        // src/assets/pieces/<slug>-1.jpg, ...
)

object PieceWriter {
    const val PIECES_DIR = "src/content/pieces"
    const val PHOTOS_DIR = "src/assets/pieces"

    fun slugify(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(60)
            .trimEnd('-')
            .ifEmpty { "piece" }

    /** Problems that stop publishing, in plain words. Empty = OK. */
    fun problems(d: PieceDraft, photoCount: Int): List<String> = buildList {
        if (photoCount == 0) add("Add at least one shop photo (the measuring photo isn't published).")
        if (d.title.isBlank()) add("Give the piece a title.")
        if (CATEGORIES.none { it.first == d.category }) add("Pick a category.")
        val price = d.price.trim().toDoubleOrNull()
        if (price == null || price <= 0) add("Enter a price (in dollars).")
        for ((label, v) in listOf("Height" to d.height, "Width" to d.width, "Mouth" to d.mouth, "Weight" to d.weight)) {
            if (v.isNotBlank() && (v.trim().toDoubleOrNull() ?: -1.0) <= 0) add("$label must be a number, like 4.5.")
        }
    }

    /**
     * Builds the piece file in the same shape Pages CMS writes, so the Stripe
     * sync, the site and Pages CMS all read it the same way. [slug] must already
     * be unique in the repository.
     */
    fun build(d: PieceDraft, slug: String, photoCount: Int): PieceFiles {
        val photoNames = (1..photoCount).map { "$slug-$it.jpg" }
        val sb = StringBuilder("---\n")
        sb.append("title: ").append(yamlString(d.title.trim())).append('\n')
        sb.append("images:\n")
        photoNames.forEach { sb.append("  - ../../assets/pieces/").append(it).append('\n') }
        sb.append("price: ").append(number(d.price)).append('\n')
        sb.append("status: available\n")
        sb.append("category: ").append(d.category).append('\n')
        sb.append("shipping: ").append(d.shipping).append('\n')
        sb.append("date: ").append(d.date).append('\n')
        for ((key, v) in listOf("height" to d.height, "width" to d.width, "mouth" to d.mouth, "weight" to d.weight)) {
            if (v.isNotBlank()) sb.append(key).append(": ").append(number(v)).append('\n')
        }
        for ((key, v) in listOf("clay" to d.clay, "glaze" to d.glaze, "care" to d.care)) {
            if (v.isNotBlank()) sb.append(key).append(": ").append(yamlString(v.trim())).append('\n')
        }
        sb.append("---\n")
        val body = d.description.trim()
        if (body.isNotEmpty()) sb.append(body).append('\n')
        return PieceFiles(
            slug = slug,
            markdownPath = "$PIECES_DIR/$slug.md",
            markdown = sb.toString(),
            photoPaths = photoNames.map { "$PHOTOS_DIR/$it" },
        )
    }

    /** 48 → "48", 5.50 → "5.5" */
    fun number(text: String): String {
        val n = text.trim().toDouble()
        return if (n == Math.floor(n) && n < 1e9) n.toLong().toString()
        else java.math.BigDecimal(text.trim()).stripTrailingZeros().toPlainString()
    }

    private val PLAIN = Regex("^[A-Za-z][A-Za-z0-9 ,.'()&/+-]*$")
    private val RESERVED = setOf("yes", "no", "true", "false", "on", "off", "null", "y", "n")

    /** Leaves simple text unquoted (like Pages CMS does) and safely quotes the rest. */
    fun yamlString(s: String): String {
        val oneLine = s.replace(Regex("\\s+"), " ")
        if (PLAIN.matches(oneLine) && oneLine.lowercase() !in RESERVED && !oneLine.endsWith(" ")) return oneLine
        val escaped = oneLine.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
