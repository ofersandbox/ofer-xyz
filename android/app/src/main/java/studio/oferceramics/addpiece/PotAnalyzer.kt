package studio.oferceramics.addpiece

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.errors.RateLimitException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import org.json.JSONObject
import java.time.Duration
import java.util.Base64

/** What Claude suggests for a piece, from its photos. Sizes are in inches; null = can't tell. */
data class Suggestion(
    val title: String,
    val description: String,
    val category: String,
    val shipping: String,
    val height: Double?,
    val width: Double?,
    val mouth: Double?,
    val glaze: String?,
    val scaleReference: String,
    val sizeConfidence: String,
)

class AnalyzeException(message: String) : Exception(message)

/**
 * Sends a piece's photos to Claude and gets back a title, description and size
 * estimates. The first photo should be the main one; a credit card or ruler in
 * it gives Claude a scale to measure against.
 */
class PotAnalyzer(private val apiKey: String) {

    /**
     * [measuring] are optional photos with a tape measure, ruler or card next to
     * the pot (e.g. one from the side, one from above): they are only used here
     * for sizes and are never published. [shop] are the photos shoppers will see,
     * main one first.
     */
    fun analyze(measuring: List<ByteArray>, shop: List<ByteArray>): Suggestion {
        require(measuring.isNotEmpty() || shop.isNotEmpty())
        val client = AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofSeconds(120))
            .build()
        try {
            val measuringSent = measuring.take(MAX_MEASURING)
            val shopSent = shop.take(if (measuringSent.isNotEmpty()) MAX_SHOP_WITH_MEASURING else MAX_SHOP)
            val photos = measuringSent + shopSent
            val content = photos.map { bytes ->
                ContentBlockParam.ofImage(
                    ImageBlockParam.builder()
                        .source(
                            Base64ImageSource.builder()
                                .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                                .data(Base64.getEncoder().encodeToString(bytes))
                                .build()
                        )
                        .build()
                )
            } + ContentBlockParam.ofText(
                TextBlockParam.builder()
                    .text(describePhotos(measuringSent.size, shopSent.size))
                    .build()
            )

            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT)
                .addUserMessageOfContentBlockParams(content)
                .outputConfig(
                    OutputConfig.builder()
                        .format(JsonOutputFormat.builder().schema(schema()).build())
                        .build()
                )
                // If Claude Opus 5.5 ever declines, let the API retry on a suitable fallback model.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build()

            val response = client.messages().create(params)
            if (response.stopReason().orElse(null) == StopReason.REFUSAL) {
                throw AnalyzeException("Claude couldn't describe this photo. Please fill in the fields yourself.")
            }
            if (response.stopReason().orElse(null) == StopReason.MAX_TOKENS) {
                throw AnalyzeException("Claude's answer was cut off. Please try again.")
            }
            val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            return parse(text)
        } catch (e: UnauthorizedException) {
            throw AnalyzeException("The Anthropic API key was rejected. Check it in Settings.")
        } catch (e: RateLimitException) {
            throw AnalyzeException("Too many requests right now. Wait a minute and try again.")
        } catch (e: AnthropicServiceException) {
            throw AnalyzeException("Claude API error (${e.statusCode()}): ${e.message}")
        } finally {
            client.close()
        }
    }

    companion object {
        const val MODEL = "claude-opus-5-5"
        const val MAX_MEASURING = 4
        const val MAX_SHOP = 3
        const val MAX_SHOP_WITH_MEASURING = 2

        fun describePhotos(measuringCount: Int, shopCount: Int): String = buildString {
            if (measuringCount > 0) {
                if (measuringCount == 1) {
                    append("The first photo is a measuring photo: the piece next to a tape measure, ruler or card. ")
                    append("Use it for the sizes. It will not be shown in the shop. ")
                } else {
                    append("The first $measuringCount photos are measuring photos of the same piece next to a tape measure, ")
                    append("ruler or card, taken from different angles. Measure each size in the photo that shows it best, ")
                    append("and check the photos against each other. They will not be shown in the shop. ")
                }
                if (shopCount > 0) append("The other ${if (shopCount == 1) "photo is the shop photo" else "$shopCount photos are the shop photos"} of the same piece. ")
            } else {
                append(if (shopCount == 1) "Here is the photo of the piece. " else "Here are $shopCount photos of the same piece; the first is the main photo. ")
            }
            append("Fill in the listing.")
        }

        fun parse(json: String): Suggestion {
            val o = try { JSONObject(json) } catch (e: Exception) {
                throw AnalyzeException("Claude's answer couldn't be read. Please try again.")
            }
            fun num(k: String): Double? =
                if (o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() && it > 0 }?.let { roundQuarter(it) }
            fun str(k: String): String? = if (o.isNull(k)) null else o.optString(k).trim().ifEmpty { null }
            val category = o.optString("category").takeIf { c -> CATEGORIES.any { it.first == c } } ?: "other"
            val shipping = o.optString("shipping").takeIf { s -> SHIPPING.any { it.first == s } } ?: "medium"
            return Suggestion(
                title = o.optString("title").trim(),
                description = o.optString("description").trim(),
                category = category,
                shipping = shipping,
                height = num("height_in"),
                width = num("width_in"),
                mouth = num("mouth_in"),
                glaze = str("glaze"),
                scaleReference = str("scale_reference") ?: "none",
                sizeConfidence = o.optString("size_confidence", "low"),
            )
        }

        private fun roundQuarter(x: Double) = Math.round(x * 4) / 4.0

        private fun schema(): JsonOutputFormat.Schema {
            fun prop(vararg pairs: Pair<String, Any>) = JsonValue.from(mapOf(*pairs))
            val nullableNumber = prop("type" to listOf("number", "null"))
            val properties = mapOf(
                "title" to prop("type" to "string"),
                "description" to prop("type" to "string"),
                "category" to prop("type" to "string", "enum" to CATEGORIES.map { it.first }),
                "shipping" to prop("type" to "string", "enum" to SHIPPING.map { it.first }),
                "height_in" to nullableNumber,
                "width_in" to nullableNumber,
                "mouth_in" to nullableNumber,
                "glaze" to prop("type" to listOf("string", "null")),
                "scale_reference" to prop("type" to "string"),
                "size_confidence" to prop("type" to "string", "enum" to listOf("low", "medium", "high")),
            )
            return JsonOutputFormat.Schema.builder()
                .putAdditionalProperty("type", JsonValue.from("object"))
                .putAdditionalProperty("properties", JsonValue.from(properties))
                .putAdditionalProperty("required", JsonValue.from(properties.keys.toList()))
                .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                .build()
        }

        private val SYSTEM_PROMPT = """
            You help a potter list handmade, one-of-a-kind ceramic pieces in their small online shop
            (Ofer Ceramics, a Maryland studio). From the photos, fill in the listing.

            title: 2 to 6 words in Title Case naming color, surface and form, like the shop's existing
            titles: "Speckled and Green Bowl", "Dark Bowl with Carvings", "Narrow Neck Blue Vase",
            "Small Snowy Bowl". Don't use words like "handmade", "beautiful" or "unique".

            description: 1 to 3 short, plain sentences a buyer would find useful: the form, the glaze
            colors and texture, any carving or pattern, and what it's good for. Warm but not salesy.
            Describe only the piece; never mention the background, a hand, or a tape measure, ruler or card.

            category: the closest fit. shipping: "small" for mugs, cups and bud vases under about 5
            inches; "large" for bowls wider than about 10 inches or vases taller than about 10 inches;
            otherwise "medium".

            Sizes, in inches, rounded to the nearest quarter inch:
            - height_in: from the base to the highest point of the rim.
            - mouth_in: the diameter of the opening at the rim.
            - width_in: the diameter at the widest point. Use null when the widest point is the rim
              (as for most bowls, plates and straight cups), so it isn't repeated.
            Measure against a reference object if one is in a photo: a credit card is 3.37 x 2.125
            inches, a US quarter is 0.955 inches across, or read a ruler or tape measure. Name what you
            used in scale_reference (e.g. "tape measure"), and set size_confidence to "high" or "medium". With no
            reference, estimate from the proportions and typical sizes of such pieces, set
            scale_reference to "none" and size_confidence to "low". Use null for a size you can't see
            at all.
            With an upright tape or ruler right beside the pot, read the height where the rim lines up
            with it. Allow for perspective: a reference nearer or farther from the camera than the pot
            looks bigger or smaller, and a photo taken from above makes the height look shorter. With
            several measuring photos, take height from a side view at the pot's level and mouth and
            width from a view looking down or a tape laid across the rim; if the photos disagree, trust
            the one with the least perspective.

            glaze: a short color description such as "Blue", "Speckled white" or "Tenmoku brown";
            null if unsure.
        """.trimIndent()
    }
}
