package com.mindtype.ai.keyboard.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mindtype.ai.keyboard.ai.GroqApiKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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

    var apiKeyInput by remember { mutableStateOf(apiKeyManager.getApiKey().orEmpty()) }
    var availableModels by remember { mutableStateOf(GroqApiKeyManager.DEFAULT_AVAILABLE_MODELS) }
    var selectedModel by remember { mutableStateOf(apiKeyManager.getModel()) }
    var isKeyVisible by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isErrorStatus by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Welcome to MindType AI",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Enable the keyboard, allow microphone access for voice typing, and add your Groq API key.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Step 1: Enable Keyboard in System Settings
        Button(
            onClick = {
                val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("1. Enable MindType Keyboard")
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Step 2: Select MindType as Active IME
        Button(
            onClick = {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("2. Select MindType as Active Input")
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Step 3: Grant Microphone Permission for Speech-to-Text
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
                    "3. Microphone Permission Granted ✓"
                } else {
                    "3. Grant Microphone Permission (Voice Typing)"
                }
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Step 4: Groq Cloud API Key Configuration Card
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
                        text = "4. Groq API Configuration",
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