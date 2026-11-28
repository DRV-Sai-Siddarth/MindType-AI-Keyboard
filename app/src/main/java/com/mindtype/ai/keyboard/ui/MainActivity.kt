package com.mindtype.ai.keyboard.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.mindtype.ai.keyboard.ai.GroqApiKeyManager
import com.mindtype.ai.keyboard.keyboard.KeyboardSettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    OnboardingScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen() {
    val context = LocalContext.current
    val apiKeyManager = remember { GroqApiKeyManager(context) }
    val keyboardSettingsManager = remember { KeyboardSettingsManager(context) }
    val uiSettings by keyboardSettingsManager.settingsFlow.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
    }

    var selectedAppearanceTab by remember(uiSettings.isImageMode) {
        mutableIntStateOf(if (uiSettings.isImageMode) 1 else 0)
    }
    var imageStatusMessage by remember { mutableStateOf<String?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val saved = keyboardSettingsManager.saveBackgroundImage(uri)
            if (saved) {
                selectedAppearanceTab = 1
                imageStatusMessage = "Image active: keys & bars are now transparent."
            } else {
                imageStatusMessage = "Failed to load selected image."
            }
        }
    }

    var apiKeyInput by remember { mutableStateOf(apiKeyManager.getApiKey().orEmpty()) }
    var availableModels by remember { mutableStateOf(GroqApiKeyManager.DEFAULT_AVAILABLE_MODELS) }
    var selectedModel by remember { mutableStateOf(apiKeyManager.getModel()) }
    var isKeyVisible by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isErrorStatus by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }

    val previewBitmap = remember(
        uiSettings.backgroundImagePath,
        uiSettings.backgroundImageTimestamp
    ) {
        val path = uiSettings.backgroundImagePath
        if (path != null && File(path).exists()) {
            BitmapFactory.decodeFile(path)?.asImageBitmap()
        } else {
            null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "MindType AI Settings",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )

        // Section 1: Keyboard Activation & Permissions
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Keyboard Setup & Permissions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("1. Enable MindType Keyboard")
                }

                Button(
                    onClick = {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("2. Select MindType as Active Input")
                }

                OutlinedButton(
                    onClick = {
                        if (!hasMicPermission) {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (hasMicPermission) {
                            "Microphone Permission Granted ✓"
                        } else {
                            "Grant Microphone Permission (Voice Typing)"
                        }
                    )
                }
            }
        }

        // Section 2: Keyboard Appearance & Themes (Color Theme OR Background Image)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Keyboard Theme & Appearance",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Live Mini Preview (Suggestion Bar + Key Row)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (uiSettings.isImageMode) Color.Black else Color(uiSettings.backgroundColor)
                        )
                ) {
                    if (uiSettings.isImageMode && previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Color.Black.copy(alpha = uiSettings.backgroundOverlayAlpha))
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Suggestion bar preview
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("hello", "world", "😊").forEach { chip ->
                                Box(
                                    modifier = Modifier
                                        .background(
                                            color = if (uiSettings.isImageMode) {
                                                Color.Transparent
                                            } else {
                                                Color(uiSettings.keyColor)
                                            },
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .border(
                                            width = if (uiSettings.isImageMode) 1.dp else 0.dp,
                                            color = if (uiSettings.isImageMode) {
                                                Color(uiSettings.letterColor).copy(alpha = 0.35f)
                                            } else {
                                                Color.Transparent
                                            },
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = chip,
                                        color = Color(uiSettings.letterColor),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        // Key row preview
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("Q", "W", "E", "R", "T", "Y").forEach { letter ->
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .background(
                                            color = if (uiSettings.isImageMode) {
                                                Color.Transparent
                                            } else {
                                                Color(uiSettings.keyColor)
                                            },
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            width = if (uiSettings.isImageMode) 1.dp else 0.dp,
                                            color = if (uiSettings.isImageMode) {
                                                Color(uiSettings.letterColor).copy(alpha = 0.25f)
                                            } else {
                                                Color.Transparent
                                            },
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                ) {
                                    Text(
                                        text = letter,
                                        color = Color(uiSettings.letterColor),
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Mutually Exclusive Mode Selector: Color Theme OR Background Image
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedAppearanceTab == 0,
                        onClick = {
                            selectedAppearanceTab = 0
                            if (uiSettings.isImageMode) {
                                keyboardSettingsManager.clearBackgroundImage()
                                imageStatusMessage = null
                            }
                        },
                        label = { Text("Color Themes") },
                        modifier = Modifier.weight(1f)
                    )

                    FilterChip(
                        selected = selectedAppearanceTab == 1,
                        onClick = {
                            selectedAppearanceTab = 1
                            if (!uiSettings.isImageMode) {
                                imagePickerLauncher.launch("image/*")
                            }
                        },
                        label = { Text("Background Image") },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (selectedAppearanceTab == 0) {
                    // MODE 0: Solid Color Themes
                    Text(
                        text = "Quick Theme Presets",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KeyboardSettingsManager.THEME_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = !uiSettings.isImageMode &&
                                        uiSettings.backgroundColor == preset.backgroundColor &&
                                        uiSettings.keyColor == preset.keyColor &&
                                        uiSettings.letterColor == preset.letterColor,
                                onClick = {
                                    keyboardSettingsManager.applyPreset(preset)
                                    imageStatusMessage = null
                                },
                                label = { Text(preset.name) }
                            )
                        }
                    }

                    ColorSwatchRow(
                        title = "Keyboard & Suggestion Bar Background Color",
                        selectedColor = uiSettings.backgroundColor,
                        onColorSelected = { keyboardSettingsManager.setBackgroundColor(it) }
                    )

                    ColorSwatchRow(
                        title = "Key & Suggestion Pill Color",
                        selectedColor = uiSettings.keyColor,
                        onColorSelected = {
                            keyboardSettingsManager.setKeyColor(it)
                            keyboardSettingsManager.setSpecialKeyColor(it)
                        }
                    )
                } else {
                    // MODE 1: Background Image (Everything Transparent except Letters)
                    Text(
                        text = "In Image Mode, the keyboard background, keys, and suggestion bar are transparent so your photo stays visible. Only letter colors can be customized.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { imagePickerLauncher.launch("image/*") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (uiSettings.backgroundImagePath != null) {
                                    "Change Image"
                                } else {
                                    "Upload Image"
                                }
                            )
                        }

                        if (uiSettings.backgroundImagePath != null) {
                            OutlinedButton(
                                onClick = {
                                    keyboardSettingsManager.clearBackgroundImage()
                                    selectedAppearanceTab = 0
                                    imageStatusMessage = null
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Remove image",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Remove")
                            }
                        }
                    }

                    if (uiSettings.backgroundImagePath != null) {
                        Text(
                            text = "Image Dimming (${(uiSettings.backgroundOverlayAlpha * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = uiSettings.backgroundOverlayAlpha,
                            onValueChange = { keyboardSettingsManager.setBackgroundOverlayAlpha(it) },
                            valueRange = 0f..0.85f
                        )
                    }

                    imageStatusMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Letter & Symbol Color is available in BOTH Color Theme and Background Image modes
                ColorSwatchRow(
                    title = "Letter & Character Color",
                    selectedColor = uiSettings.letterColor,
                    onColorSelected = { keyboardSettingsManager.setLetterColor(it) }
                )
            }
        }

        // Section 3: Typing Feedback & Auto-Correct
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Vibration,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Typing Feedback & Auto-Correct",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sound on Keypress", fontWeight = FontWeight.Medium)
                        Text(
                            "Play subtle click audio when typing keys",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = uiSettings.soundEnabled,
                        onCheckedChange = { keyboardSettingsManager.setSoundEnabled(it) }
                    )
                }

                Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Vibrate on Keypress", fontWeight = FontWeight.Medium)
                        Text(
                            "Haptic feedback vibration when pressing keys",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = uiSettings.vibrateEnabled,
                        onCheckedChange = { keyboardSettingsManager.setVibrateEnabled(it) }
                    )
                }

                Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Spellcheck,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Auto-Correct on Space", fontWeight = FontWeight.Medium)
                        }
                        Text(
                            if (uiSettings.autoCorrectEnabled) {
                                "Enabled: Automatically replaces misspelled words when pressing Space."
                            } else {
                                "Disabled: Shows word suggestions in the bar without replacing until tapped."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = uiSettings.autoCorrectEnabled,
                        onCheckedChange = { keyboardSettingsManager.setAutoCorrectEnabled(it) }
                    )
                }
            }
        }

        // Section 4: Groq Cloud API Key Configuration Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = "API Key",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Groq AI Configuration",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Your API key is encrypted locally on your device using Android Keystore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = {
                        apiKeyInput = it
                        statusMessage = null
                    },
                    label = { Text("Groq API Key (gsk_...)") },
                    placeholder = { Text("gsk_xxxxxxxxxxxxxxxxxxxx") },
                    singleLine = true,
                    visualTransformation = if (isKeyVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { isKeyVisible = !isKeyVisible }) {
                            Icon(
                                imageVector = if (isKeyVisible) {
                                    Icons.Default.VisibilityOff
                                } else {
                                    Icons.Default.Visibility
                                },
                                contentDescription = if (isKeyVisible) "Hide key" else "Show key"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Model",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(6.dp))

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableModels.forEach { modelId ->
                        FilterChip(
                            selected = selectedModel == modelId,
                            onClick = {
                                selectedModel = modelId
                                apiKeyManager.saveModel(modelId)
                            },
                            label = { Text(modelId) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val trimmed = apiKeyInput.trim()
                            if (trimmed.isEmpty()) {
                                isErrorStatus = true
                                statusMessage = "Please enter a valid Groq API key."
                            } else {
                                apiKeyManager.saveApiKey(trimmed)
                                apiKeyManager.saveModel(selectedModel)
                                isErrorStatus = false
                                statusMessage = "API key saved securely."
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save Key")
                    }

                    OutlinedButton(
                        enabled = !isVerifying && apiKeyInput.isNotBlank(),
                        onClick = {
                            val trimmed = apiKeyInput.trim()
                            coroutineScope.launch {
                                isVerifying = true
                                statusMessage = "Verifying key & loading accessible models..."
                                isErrorStatus = false

                                val result = verifyAndFetchGroqModels(trimmed, selectedModel)
                                isVerifying = false
                                result.fold(
                                    onSuccess = { (fetchedModels, activeModel) ->
                                        if (fetchedModels.isNotEmpty()) {
                                            availableModels = fetchedModels
                                        }
                                        selectedModel = activeModel
                                        apiKeyManager.saveApiKey(trimmed)
                                        apiKeyManager.saveModel(activeModel)
                                        isErrorStatus = false
                                        statusMessage = "Verified & saved! Active model: $activeModel"
                                    },
                                    onFailure = { error ->
                                        isErrorStatus = true
                                        statusMessage = error.message ?: "Verification failed."
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isVerifying) "Testing..." else "Verify & Save")
                    }
                }

                if (apiKeyInput.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            apiKeyManager.clearApiKey()
                            apiKeyInput = ""
                            isErrorStatus = false
                            statusMessage = "API key removed."
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Clear Key", color = MaterialTheme.colorScheme.error)
                    }
                }

                statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isErrorStatus) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                TextButton(
                    onClick = {
                        val browserIntent = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://console.groq.com/keys")
                        )
                        context.startActivity(browserIntent)
                    },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("Get a free API key at console.groq.com →")
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    title: String,
    selectedColor: Long,
    onColorSelected: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KeyboardSettingsManager.COLOR_SWATCHES.forEach { swatch ->
                val isSelected = selectedColor == swatch
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(swatch))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray,
                            shape = CircleShape
                        )
                        .clickable { onColorSelected(swatch) }
                )
            }
        }
    }
}

private suspend fun verifyAndFetchGroqModels(
    apiKey: String,
    preferredModel: String
): Result<Pair<List<String>, String>> = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        val modelsRequest = Request.Builder()
            .url("https://api.groq.com/openai/v1/models")
            .addHeader("Authorization", "Bearer $apiKey")
            .get()
            .build()

        val accessibleChatModels = mutableListOf<String>()
        client.newCall(modelsRequest).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                } catch (_: Exception) {
                    null
                }
                return@withContext Result.failure(
                    Exception(detail ?: "Invalid API key (HTTP ${response.code})")
                )
            }

            val dataArray = JSONObject(body).optJSONArray("data") ?: JSONArray()
            for (i in 0 until dataArray.length()) {
                val modelObj = dataArray.getJSONObject(i)
                val id = modelObj.optString("id")
                val active = modelObj.optBoolean("active", true)
                val isNonChat = id.contains("whisper", ignoreCase = true) ||
                        id.contains("orpheus", ignoreCase = true) ||
                        id.contains("guard", ignoreCase = true) ||
                        id.contains("tts", ignoreCase = true)
                if (active && id.isNotBlank() && !isNonChat) {
                    accessibleChatModels.add(id)
                }
            }
        }

        val modelToTest = when {
            preferredModel in accessibleChatModels -> preferredModel
            GroqApiKeyManager.DEFAULT_MODEL in accessibleChatModels -> GroqApiKeyManager.DEFAULT_MODEL
            accessibleChatModels.isNotEmpty() -> accessibleChatModels.first()
            else -> preferredModel
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "user").put("content", "Reply with OK"))
        }

        val payload = JSONObject().apply {
            put("model", modelToTest)
            put("messages", messages)
            put("max_tokens", 5)
        }

        val chatRequest = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(chatRequest).execute().use { response ->
            if (response.isSuccessful) {
                val displayList = if (accessibleChatModels.isNotEmpty()) {
                    accessibleChatModels.sorted()
                } else {
                    GroqApiKeyManager.DEFAULT_AVAILABLE_MODELS
                }
                Result.success(Pair(displayList, modelToTest))
            } else {
                val body = response.body?.string().orEmpty()
                val detail = try {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                } catch (_: Exception) {
                    null
                }
                Result.failure(
                    Exception(detail ?: "Model $modelToTest rejected (HTTP ${response.code})")
                )
            }
        }
    } catch (e: Exception) {
        Result.failure(Exception("Network error: ${e.localizedMessage}"))
    }
}