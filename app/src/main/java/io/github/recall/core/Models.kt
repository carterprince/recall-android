package io.github.recall.core

import org.json.JSONArray
import org.json.JSONObject

enum class Align { Start, Center, End }

sealed interface Block {
    data class Text(val markup: String, val align: Align) : Block
    data class Image(val file: String, val align: Align) : Block
    data class Audio(val file: String) : Block
    data object Rule : Block
    data class Table(val rows: List<List<String>>) : Block
    data class Hint(val label: String, val blocks: List<Block>) : Block
}

data class Card(
    val id: Long,
    val deckName: String,
    val question: List<Block>,
    val answer: List<Block>,
    val questionSounds: List<String>,
    val answerSounds: List<String>,
    val fontPx: Float?,
    /** Predicted recall now; null for a new card (or after undo). */
    val recall: Float?,
    /** Studied cards below target recall, when known. */
    val inProgress: Int?,
)

data class Deck(
    val id: Long,
    val name: String,
    val depth: Int,
    val cards: Int,
    val new: Int,
    val belowTarget: Int,
    val meanRecall: Float?,
    val inStudyAll: Boolean,
) {
    val shortName get() = name.substringAfterLast("::")
}

data class Settings(val targetRecall: Float = 0.9f, val inProgress: Int = 8, val newPerDay: Int? = null, val restAnswered: Boolean = true) {
    fun toJson(): String = JSONObject().apply {
        put("targetRecall", targetRecall.toDouble())
        put("inProgress", inProgress)
        put("newPerDay", newPerDay ?: JSONObject.NULL)
        put("restAnswered", restAnswered)
    }.toString()
}

data class Home(val decks: List<Deck>, val rwkv: Boolean, val modelError: String?, val settings: Settings)

data class ImportSummary(val notes: Int, val cards: Int, val reviews: Int, val media: Int)

data class SyncAccount(val url: String, val username: String)

data class SyncResult(val changed: Boolean, val raced: Boolean, val uploaded: Int, val downloaded: Int)

private fun JSONObject.optStringOrNull(key: String) = if (isNull(key)) null else getString(key)
private fun JSONObject.optFloatOrNull(key: String) = if (isNull(key)) null else getDouble(key).toFloat()
private fun JSONObject.optIntOrNull(key: String) = if (isNull(key)) null else getInt(key)
private fun JSONArray.strings() = List(length()) { getString(it) }
private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

private fun align(s: String) = when (s) { "start" -> Align.Start; "end" -> Align.End; else -> Align.Center }

private fun blocks(a: JSONArray): List<Block> = a.objects().map { b ->
    when (b.getString("type")) {
        "text" -> Block.Text(b.getString("markup"), align(b.getString("align")))
        "image" -> Block.Image(b.getString("file"), align(b.getString("align")))
        "audio" -> Block.Audio(b.getString("file"))
        "table" -> Block.Table(b.getJSONArray("rows").let { rows -> List(rows.length()) { rows.getJSONArray(it).strings() } })
        "hint" -> Block.Hint(b.getString("label"), blocks(b.getJSONArray("blocks")))
        else -> Block.Rule
    }
}

object Parse {
    /** A card, or null when the JSON is `null` (nothing to study). */
    fun card(json: String): Card? {
        if (json == "null") return null
        val o = JSONObject(json)
        return Card(
            id = o.getLong("cardId"),
            deckName = o.getString("deckName"),
            question = blocks(o.getJSONArray("question")),
            answer = blocks(o.getJSONArray("answer")),
            questionSounds = o.getJSONArray("questionSounds").strings(),
            answerSounds = o.getJSONArray("answerSounds").strings(),
            fontPx = o.optFloatOrNull("fontPx"),
            recall = o.optFloatOrNull("recall"),
            inProgress = o.optIntOrNull("inProgress"),
        )
    }

    fun settings(o: JSONObject) = Settings(
        targetRecall = o.getDouble("targetRecall").toFloat(),
        inProgress = o.getInt("inProgress"),
        newPerDay = o.optIntOrNull("newPerDay"),
        restAnswered = o.getBoolean("restAnswered"),
    )

    fun home(json: String): Home {
        val o = JSONObject(json)
        val decks = o.getJSONArray("decks").objects().map {
            Deck(it.getLong("id"), it.getString("name"), it.getInt("depth"), it.getInt("cards"), it.getInt("new"),
                it.getInt("belowTarget"), it.optFloatOrNull("meanRecall"), it.getBoolean("inStudyAll"))
        }
        return Home(decks, o.getBoolean("rwkv"), o.optStringOrNull("modelError"), settings(o.getJSONObject("settings")))
    }

    fun import(json: String) = JSONObject(json).let { ImportSummary(it.getInt("notes"), it.getInt("cards"), it.getInt("reviews"), it.getInt("media")) }

    fun account(json: String): SyncAccount? = if (json == "null") null else JSONObject(json).let { SyncAccount(it.getString("url"), it.getString("username")) }

    fun sync(json: String) = JSONObject(json).let { SyncResult(it.getBoolean("changed"), it.getBoolean("raced"), it.getInt("uploaded"), it.getInt("downloaded")) }
}
