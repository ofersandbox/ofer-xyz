package studio.oferceramics.addpiece

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val Clay = Color(0xFF8A4B2F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Clay, secondary = Clay)) {
                val vm: AddPieceViewModel = viewModel()
                var showSettings by rememberSaveable { mutableStateOf(!vm.settings.canPublish) }
                if (showSettings) SettingsScreen(vm) { showSettings = false }
                else AddPieceScreen(vm) { showSettings = true }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPieceScreen(vm: AddPieceViewModel, openSettings: () -> Unit) {
    val context = LocalContext.current
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraForMeasuring by rememberSaveable { mutableStateOf(false) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        pendingCameraUri?.let { if (ok) { if (cameraForMeasuring) vm.addMeasuring(listOf(it)) else vm.addPhotos(listOf(it)) } }
        pendingCameraUri = null
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { vm.addPhotos(it) }
    val pickMeasuring = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(PotAnalyzer.MAX_MEASURING)) { vm.addMeasuring(it) }
    val imagesOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    fun launchCamera(measuring: Boolean) {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        val file = File(dir, "pot-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        pendingCameraUri = uri
        cameraForMeasuring = measuring
        takePicture.launch(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add a piece") },
                actions = { IconButton(onClick = openSettings) { Icon(Icons.Filled.Settings, "Settings") } },
            )
        },
    ) { pad ->
        val d = vm.draft
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!vm.settings.canAnalyze) Notice("Add an Anthropic API key in Settings to fill in the details from the photo. You can still type them yourself.")

            Text("📏 Measuring photos", fontWeight = FontWeight.SemiBold)
            Text(
                "Optional. The pot next to a tape measure, ruler or credit card, so the sizes can be measured. " +
                    "For better accuracy add up to ${PotAnalyzer.MAX_MEASURING}: one from the side at the pot's level " +
                    "for height, one looking down with the tape across the rim for the opening. Never put on the site.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (vm.measuringPhotos.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.measuringPhotos, key = { it.toString() }) { uri ->
                    Box(Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Color.LightGray, RoundedCornerShape(8.dp))) {
                        Thumbnail(uri)
                        RemoveButton("Remove measuring photo", Modifier.align(Alignment.TopEnd)) { vm.removeMeasuring(uri) }
                    }
                }
            }
            val roomForMore = vm.measuringPhotos.size < PotAnalyzer.MAX_MEASURING
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { launchCamera(measuring = true) }, enabled = roomForMore) {
                    Text(if (vm.measuringPhotos.isEmpty()) "Take measuring photo" else "Add another")
                }
                TextButton(onClick = { pickMeasuring.launch(imagesOnly) }, enabled = roomForMore) { Text("From gallery") }
            }

            HorizontalDivider()
            Text("Shop photos", fontWeight = FontWeight.SemiBold)
            Text("Just the pot — these are what shoppers see.", style = MaterialTheme.typography.bodySmall)
            if (vm.photos.isNotEmpty()) PhotoStrip(vm.photos, onRemove = vm::removePhoto, onMakeMain = vm::makeMain)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { launchCamera(measuring = false) }) { Text("Take photo") }
                OutlinedButton(onClick = { pickPhotos.launch(imagesOnly) }) { Text("From gallery") }
            }

            if ((vm.photos.isNotEmpty() || vm.measuringPhotos.isNotEmpty()) && vm.settings.canAnalyze) {
                OutlinedButton(onClick = vm::analyze, enabled = !vm.analyzing) {
                    Text(if (vm.analyzing) "Looking at the photo…" else "✨ Fill in from photos")
                }
            }
            if (vm.analyzing) LinearProgressIndicator(Modifier.fillMaxWidth())
            vm.analyzeNote?.let { Notice(it) }
            vm.analyzeError?.let { Notice(it, error = true) }

            HorizontalDivider()
            Field("Title", d.title) { v -> vm.update { it.copy(title = v) } }
            Field("Price (USD)", d.price, KeyboardType.Decimal) { v -> vm.update { it.copy(price = v) } }
            Dropdown("Category", CATEGORIES, d.category) { v ->
                vm.update { it.copy(category = v, shipping = if (v == "mugs-cups") "small" else it.shipping) }
            }
            Dropdown("Shipping box", SHIPPING, d.shipping) { v -> vm.update { it.copy(shipping = v) } }

            Text("Size and weight (leave blank if unknown)", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Height in", d.height, KeyboardType.Decimal, Modifier.weight(1f)) { v -> vm.update { it.copy(height = v) } }
                Field("Width in", d.width, KeyboardType.Decimal, Modifier.weight(1f)) { v -> vm.update { it.copy(width = v) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Mouth in", d.mouth, KeyboardType.Decimal, Modifier.weight(1f)) { v -> vm.update { it.copy(mouth = v) } }
                Field("Weight oz", d.weight, KeyboardType.Decimal, Modifier.weight(1f)) { v -> vm.update { it.copy(weight = v) } }
            }
            Field("Glaze", d.glaze) { v -> vm.update { it.copy(glaze = v) } }
            Field("Clay", d.clay) { v -> vm.update { it.copy(clay = v) } }
            Field("Care (e.g. Dishwasher safe)", d.care) { v -> vm.update { it.copy(care = v) } }
            OutlinedTextField(
                value = d.description, onValueChange = { v -> vm.update { it.copy(description = v) } },
                label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
            )

            val working = vm.publish is PublishState.Working
            Button(onClick = vm::publish, enabled = !working && !vm.analyzing, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (working) "Publishing…" else "Publish to the shop")
            }
            Text(
                "Publishing saves the piece to GitHub as Available. The site then creates its Stripe Buy link and goes live in about 5 minutes.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    when (val p = vm.publish) {
        is PublishState.Working -> AlertDialog(
            onDismissRequest = {}, confirmButton = {},
            title = { Text("Publishing") },
            text = { Column { Text(p.step); Spacer(Modifier.height(12.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) } },
        )
        is PublishState.Done -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Published 🎉") },
            text = {
                Text(
                    "Saved to GitHub. In about 5 minutes it will be on the site at\nofer-ceramics.studio/piece/${p.slug}/ with its Buy button." +
                        when (p.savedToPhone) {
                            0 -> ""
                            1 -> "\n\nThe photo was also saved to the \"${PhoneGallery.FOLDER}\" folder on this phone."
                            else -> "\n\n${p.savedToPhone} photos were also saved to the \"${PhoneGallery.FOLDER}\" folder on this phone."
                        }
                )
            },
            confirmButton = { TextButton(onClick = vm::startOver) { Text("Add another") } },
            dismissButton = {
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.commitUrl))) }) { Text("View on GitHub") }
            },
        )
        is PublishState.Failed -> AlertDialog(
            onDismissRequest = vm::dismissPublishMessage,
            title = { Text("Not published yet") },
            text = { Text(p.message) },
            confirmButton = { TextButton(onClick = vm::dismissPublishMessage) { Text("OK") } },
        )
        PublishState.Idle -> {}
    }
}

@Composable
private fun PhotoStrip(photos: List<Uri>, onRemove: (Uri) -> Unit, onMakeMain: (Uri) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(photos, key = { it.toString() }) { uri ->
            val main = uri == photos.first()
            Box(
                Modifier.size(104.dp).clip(RoundedCornerShape(8.dp))
                    .border(if (main) 3.dp else 1.dp, if (main) Clay else Color.LightGray, RoundedCornerShape(8.dp))
                    .clickable { onMakeMain(uri) },
            ) {
                Thumbnail(uri)
                if (main) Text(
                    "Main", color = Color.White, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                        .background(Clay, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
                RemoveButton("Remove photo", Modifier.align(Alignment.TopEnd)) { onRemove(uri) }
            }
        }
    }
    Text("Tap a photo to make it the main one.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RemoveButton(label: String, modifier: Modifier, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = modifier) {
        Box(Modifier.size(26.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, label, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }

@Composable
private fun Thumbnail(uri: Uri) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = PhotoPrep.jpeg(context, uri, 320, quality = 80)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
            }.getOrNull()
        }
    }
    bitmap?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
}

@Composable
private fun Field(
    label: String, value: String, keyboard: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit,
) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard), modifier = modifier,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dropdown(label: String, options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == value }?.second ?: "",
            onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onChange(key); open = false })
            }
        }
    }
}

@Composable
private fun Notice(text: String, error: Boolean = false) {
    Surface(
        color = if (error) Color(0xFFFDECEA) else Color(0xFFF3EDE4),
        shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
    ) { Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AddPieceViewModel, close: () -> Unit) {
    var s by remember { mutableStateOf(vm.settings) }
    BackHandler(onBack = close)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("These keys stay on this phone only, encrypted. See the README section \"Add pieces from your phone\" for how to make them.",
                style = MaterialTheme.typography.bodySmall)
            Secret("Anthropic API key (sk-ant-…)", s.anthropicKey) { s = s.copy(anthropicKey = it) }
            Secret("GitHub token (github_pat_…)", s.githubToken) { s = s.copy(githubToken = it) }
            Field("GitHub repository", s.repo) { s = s.copy(repo = it) }
            Field("Branch", s.branch) { s = s.copy(branch = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveSettings(s); close() }) { Text("Save") }
                OutlinedButton(onClick = { vm.saveSettings(s); vm.checkConnection() }, enabled = s.githubToken.isNotBlank()) {
                    Text("Save & test GitHub")
                }
            }
            vm.connectionNote?.let { Notice(it, error = it.startsWith("✗")) }
        }
    }
}

@Composable
private fun Secret(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    modifier = Modifier.fillMaxWidth(),
)
