package studio.oferceramics.addpiece

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

sealed interface PublishState {
    data object Idle : PublishState
    data class Working(val step: String) : PublishState
    data class Done(val slug: String, val commitUrl: String) : PublishState
    data class Failed(val message: String) : PublishState
}

class AddPieceViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)

    var settings by mutableStateOf(store.load()); private set
    var photos by mutableStateOf(listOf<Uri>()); private set          // shop photos: published
    var measuringPhoto by mutableStateOf<Uri?>(null); private set     // with tape/card: Claude only, never published
    var draft by mutableStateOf(PieceDraft()); private set

    var analyzing by mutableStateOf(false); private set
    var analyzeNote by mutableStateOf<String?>(null); private set   // e.g. "Sizes measured against a credit card"
    var analyzeError by mutableStateOf<String?>(null); private set
    var publish by mutableStateOf<PublishState>(PublishState.Idle); private set
    var connectionNote by mutableStateOf<String?>(null); private set

    fun saveSettings(s: AppSettings) { store.save(s); settings = store.load(); connectionNote = null }

    fun update(change: (PieceDraft) -> PieceDraft) { draft = change(draft) }

    fun addPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val hadNone = photos.isEmpty() && measuringPhoto == null
        photos = (photos + uris).distinct()
        // First photo in and nothing typed yet: fill the form in straight away.
        if (hadNone && draft.title.isBlank() && settings.canAnalyze) analyze()
    }

    fun removePhoto(uri: Uri) { photos = photos - uri }
    fun makeMain(uri: Uri) { photos = listOf(uri) + (photos - uri) }

    fun setMeasuring(uri: Uri) {
        measuringPhoto = uri
        // The sizes come from this photo, so read it straight away. If the form is
        // already filled in, only the sizes are updated so nothing typed is lost.
        if (settings.canAnalyze) analyze(sizesOnly = draft.title.isNotBlank())
    }

    fun clearMeasuring() { measuringPhoto = null }

    fun analyze() = analyze(sizesOnly = false)

    private fun analyze(sizesOnly: Boolean) {
        if ((photos.isEmpty() && measuringPhoto == null) || analyzing) return
        analyzing = true; analyzeError = null; analyzeNote = null
        val ctx = getApplication<Application>()
        val measuring = measuringPhoto
        val shop = photos.take(PotAnalyzer.MAX_PHOTOS)
        viewModelScope.launch {
            try {
                val s = withContext(Dispatchers.IO) {
                    fun prep(u: Uri) = PhotoPrep.jpeg(ctx, u, PhotoPrep.CLAUDE_MAX, quality = 85)
                    PotAnalyzer(settings.anthropicKey).analyze(measuring?.let(::prep), shop.map(::prep))
                }
                fun fmt(x: Double?) = x?.let { PieceWriter.number(it.toString()) } ?: ""
                // Fill in Claude's suggestions, but keep anything the price/weight/clay/care fields already have.
                draft = if (sizesOnly) draft.copy(height = fmt(s.height), width = fmt(s.width), mouth = fmt(s.mouth))
                else draft.copy(
                    title = s.title,
                    description = s.description,
                    category = s.category,
                    shipping = s.shipping,
                    height = fmt(s.height),
                    width = fmt(s.width),
                    mouth = fmt(s.mouth),
                    glaze = s.glaze ?: draft.glaze,
                )
                analyzeNote = if (s.scaleReference.equals("none", ignoreCase = true))
                    "Sizes are rough guesses: no tape measure, ruler or card was found. Add a measuring photo, or check them yourself."
                else "Sizes measured against: ${s.scaleReference} (${s.sizeConfidence} confidence). Please check them."
            } catch (e: Exception) {
                analyzeError = e.message ?: "Something went wrong reading the photo."
            } finally {
                analyzing = false
            }
        }
    }

    fun checkConnection() {
        connectionNote = "Checking…"
        viewModelScope.launch {
            connectionNote = try {
                withContext(Dispatchers.IO) { GitHubPublisher(settings.githubToken, settings.repo, settings.branch).check() }
            } catch (e: Exception) { "✗ " + (e.message ?: "Couldn't connect.") }
        }
    }

    fun publish() {
        val problems = PieceWriter.problems(draft, photos.size)
        if (problems.isNotEmpty()) { publish = PublishState.Failed(problems.joinToString("\n")); return }
        if (!settings.canPublish) { publish = PublishState.Failed("Add your GitHub token in Settings first."); return }
        val ctx = getApplication<Application>()
        val d = draft
        val pics = photos
        publish = PublishState.Working("Preparing photos…")
        viewModelScope.launch {
            publish = try {
                withContext(Dispatchers.IO) {
                    val gh = GitHubPublisher(settings.githubToken, settings.repo, settings.branch)
                    val jpegs = pics.map { PhotoPrep.jpeg(ctx, it, PhotoPrep.SITE_MAX) }
                    publish = PublishState.Working("Checking the name is free…")
                    val slug = gh.uniqueSlug("${d.date}-${PieceWriter.slugify(d.title)}")
                    val files = PieceWriter.build(d, slug, pics.size)
                    val payload = linkedMapOf<String, ByteArray>()
                    files.photoPaths.zip(jpegs).forEach { (path, bytes) -> payload[path] = bytes }
                    payload[files.markdownPath] = files.markdown.toByteArray()
                    val url = gh.publish(payload, "Add piece: ${d.title.trim()} (via Add Piece app)") {
                        publish = PublishState.Working(it)
                    }
                    PublishState.Done(slug, url)
                }
            } catch (e: Exception) {
                PublishState.Failed(e.message ?: "Publishing failed.")
            }
        }
    }

    fun dismissPublishMessage() { if (publish !is PublishState.Working) publish = PublishState.Idle }

    fun startOver() {
        photos = emptyList(); measuringPhoto = null
        draft = PieceDraft(date = LocalDate.now())
        analyzeNote = null; analyzeError = null; publish = PublishState.Idle
    }
}
