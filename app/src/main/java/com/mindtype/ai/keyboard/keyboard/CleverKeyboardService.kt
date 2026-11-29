package com.mindtype.ai.keyboard.keyboard

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.inputmethodservice.InputMethodService
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.mindtype.ai.keyboard.ai.AIEngineService
import com.mindtype.ai.keyboard.ai.GroqApiKeyManager
import com.mindtype.ai.keyboard.ai.IAICallback
import com.mindtype.ai.keyboard.ai.IAIEngineService
import com.mindtype.ai.keyboard.clipboard.AppDatabase
import com.mindtype.ai.keyboard.clipboard.ClipboardItem
import com.mindtype.ai.keyboard.clipboard.ClipboardManagerHelper
import com.mindtype.ai.keyboard.engine.TextNormalizer
import com.mindtype.ai.keyboard.suggestions.CandidateItem
import com.mindtype.ai.keyboard.suggestions.SuggestionBar
import com.mindtype.ai.keyboard.suggestions.SuggestionPipeline
import com.mindtype.ai.keyboard.suggestions.SuggestionType
import com.mindtype.ai.keyboard.ui.AIDrawerLayout
import com.mindtype.ai.keyboard.ui.GoogleEmojiPickerLayout
import com.mindtype.ai.keyboard.ui.MainActivity
import com.mindtype.ai.keyboard.ui.TranslateDrawerLayout
import com.mindtype.ai.keyboard.ui.VoiceInputDrawerLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

enum class ShiftState { LOWER, SHIFT_ONCE, CAPS_LOCK }
enum class KeyboardPage { QWERTY, SYMBOLS_PRIMARY, SYMBOLS_SECONDARY, EMOJI, CLIPBOARD, AI, TRANSLATE, VOICE }

class CleverKeyboardService : InputMethodService(),
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private var aiService: IAIEngineService? = null
    private var isBound = false
    private var serviceReadyDeferred: CompletableDeferred<IAIEngineService>? = null
    private var aiIdleUnbindJob: Job? = null

    private lateinit var clipboardHelper: ClipboardManagerHelper
    private lateinit var suggestionPipeline: SuggestionPipeline
    private lateinit var apiKeyManager: GroqApiKeyManager
    private lateinit var settingsManager: KeyboardSettingsManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val keyboardScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var suggestionJob: Job? = null

    private val cachedAudioManager: AudioManager? by lazy {
        getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private val cachedVibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private val tickVibrationEffect: VibrationEffect by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        } else {
            VibrationEffect.createOneShot(12L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    private val candidatesState = mutableStateOf<List<CandidateItem>>(emptyList())
    private val hasApiKeyState = mutableStateOf(false)
    private val aiStatusState = mutableStateOf<String?>(null)

    private val targetLanguageState = mutableStateOf(GroqApiKeyManager.DEFAULT_TARGET_LANGUAGE)
    private val translateSourcePreviewState = mutableStateOf("")
    private val translatedOutputState = mutableStateOf("")
    private val isTranslatingState = mutableStateOf(false)
    private val translateStatusState = mutableStateOf<String?>(null)

    private var speechRecognizer: SpeechRecognizer? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val hasMicPermissionState = mutableStateOf(false)
    private val isListeningState = mutableStateOf(false)
    private val voiceRmsState = mutableFloatStateOf(0f)
    private val voicePartialTextState = mutableStateOf("")
    private val voiceErrorState = mutableStateOf<String?>(null)

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val stub = IAIEngineService.Stub.asInterface(service)
            aiService = stub
            isBound = true
            serviceReadyDeferred?.complete(stub)
            scheduleAIIdleUnbind()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            aiService = null
            isBound = false
            serviceReadyDeferred = null
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        apiKeyManager = GroqApiKeyManager(applicationContext)
        settingsManager = KeyboardSettingsManager(applicationContext)
        hasApiKeyState.value = apiKeyManager.hasApiKey()
        targetLanguageState.value = apiKeyManager.getTargetLanguage()
        hasMicPermissionState.value = checkMicPermission()

        clipboardHelper = ClipboardManagerHelper(applicationContext)
        clipboardHelper.startListening()

        suggestionPipeline = SuggestionPipeline(applicationContext)
        suggestionPipeline.warmUpAsync()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            suggestionPipeline.trimMemory(releaseAll = level >= TRIM_MEMORY_COMPLETE)
            if (level >= TRIM_MEMORY_MODERATE) {
                unbindAIEngineService()
            }
        }
    }

    private fun checkMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun performKeyFeedback(isDeleteOrSpace: Boolean = false) {
        val currentSettings = settingsManager.getSettings()

        if (currentSettings.soundEnabled) {
            val soundType = if (isDeleteOrSpace) {
                AudioManager.FX_KEYPRESS_SPACEBAR
            } else {
                AudioManager.FX_KEYPRESS_STANDARD
            }
            cachedAudioManager?.playSoundEffect(soundType, -1f)
        }

        if (currentSettings.vibrateEnabled) {
            val vibrator = cachedVibrator ?: return
            if (vibrator.hasVibrator()) {
                vibrator.vibrate(tickVibrationEffect)
            }
        }
    }

    private suspend fun ensureAIServiceConnected(): IAIEngineService? {
        aiService?.let {
            scheduleAIIdleUnbind()
            return it
        }

        var deferred = serviceReadyDeferred
        if (deferred == null) {
            val newDeferred = CompletableDeferred<IAIEngineService>()
            serviceReadyDeferred = newDeferred
            val bound = try {
                val intent = Intent(this, AIEngineService::class.java)
                bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (_: Exception) {
                false
            }
            if (!bound) {
                serviceReadyDeferred = null
                return null
            }
            deferred = newDeferred
        }

        return withTimeoutOrNull(3500L) {
            deferred.await()
        }
    }

    private fun warmUpAIServiceOnDemand() {
        keyboardScope.launch {
            ensureAIServiceConnected()
        }
    }

    private fun scheduleAIIdleUnbind() {
        aiIdleUnbindJob?.cancel()
        aiIdleUnbindJob = keyboardScope.launch {
            delay(AI_IDLE_UNBIND_MS)
            unbindAIEngineService()
        }
    }

    private fun unbindAIEngineService() {
        aiIdleUnbindJob?.cancel()
        aiIdleUnbindJob = null
        if (isBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Exception) {
            }
        }
        aiService = null
        isBound = false
        serviceReadyDeferred = null
    }

    private fun openSettingsActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun requestVoiceAudioFocus() {
        val audioManager = cachedAudioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()
        audioFocusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonVoiceAudioFocus() {
        val audioManager = cachedAudioManager ?: return
        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
    }

    private fun startVoiceListening() {
        hasMicPermissionState.value = checkMicPermission()
        if (!hasMicPermissionState.value) {
            voiceErrorState.value = "Microphone permission not granted."
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
            voiceErrorState.value = "Speech recognition service is not available on this device."
            return
        }

        stopVoiceListening(commitPending = false)
        requestVoiceAudioFocus()

        voiceErrorState.value = null
        voicePartialTextState.value = ""
        voiceRmsState.floatValue = 0f

        val recognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningState.value = true
                voiceErrorState.value = null
            }

            override fun onBeginningOfSpeech() {
                isListeningState.value = true
            }

            override fun onRmsChanged(rmsdB: Float) {
                voiceRmsState.floatValue = rmsdB
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isListeningState.value = false
            }

            override fun onError(error: Int) {
                isListeningState.value = false
                voiceRmsState.floatValue = 0f
                currentInputConnection?.finishComposingText()
                abandonVoiceAudioFocus()

                voiceErrorState.value = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap mic to try again."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Tap mic to try again."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                    else -> "Voice input stopped (code $error). Tap mic to retry."
                }
            }

            override fun onResults(results: Bundle?) {
                isListeningState.value = false
                voiceRmsState.floatValue = 0f
                abandonVoiceAudioFocus()
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val finalSpoken = matches?.firstOrNull()?.trim().orEmpty()

                val ic = currentInputConnection
                if (finalSpoken.isNotEmpty() && ic != null) {
                    val needsLeadingSpace = ic.getTextBeforeCursor(1, 0)
                        ?.firstOrNull()
                        ?.let { !it.isWhitespace() } == true
                    val formatted = if (needsLeadingSpace) " $finalSpoken " else "$finalSpoken "
                    ic.commitText(formatted, 1)
                    updateSuggestions()
                } else {
                    ic?.finishComposingText()
                }
                voicePartialTextState.value = ""
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partialMatches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = partialMatches?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotEmpty()) {
                    voicePartialTextState.value = partial
                    val ic = currentInputConnection
                    if (ic != null) {
                        val needsLeadingSpace = ic.getTextBeforeCursor(1, 0)
                            ?.firstOrNull()
                            ?.let { !it.isWhitespace() } == true
                        val composing = if (needsLeadingSpace) " $partial" else partial
                        ic.setComposingText(composing, 1)
                    }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            recognizer.startListening(recognizerIntent)
            isListeningState.value = true
        } catch (e: Exception) {
            isListeningState.value = false
            abandonVoiceAudioFocus()
            voiceErrorState.value = e.localizedMessage ?: "Failed to start microphone."
        }
    }

    private fun stopVoiceListening(commitPending: Boolean = true) {
        try {
            if (commitPending) {
                currentInputConnection?.finishComposingText()
            }
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            speechRecognizer = null
            isListeningState.value = false
            voiceRmsState.floatValue = 0f
            abandonVoiceAudioFocus()
        }
    }

    private fun prepareTranslatePanel() {
        warmUpAIServiceOnDemand()
        hasApiKeyState.value = apiKeyManager.hasApiKey()
        targetLanguageState.value = apiKeyManager.getTargetLanguage()
        translatedOutputState.value = ""
        translateStatusState.value = null

        val ic = currentInputConnection
        val selected = ic?.getSelectedText(0)?.toString().orEmpty()
        val before = ic?.getTextBeforeCursor(500, 0)?.toString().orEmpty()
        val sourceText = selected.ifBlank { before }.trim()
        translateSourcePreviewState.value = sourceText

        if (hasApiKeyState.value && sourceText.isNotBlank()) {
            executeTranslation(targetLanguageState.value)
        }
    }

    private fun executeTranslation(targetLanguage: String) {
        hasApiKeyState.value = apiKeyManager.hasApiKey()
        if (!hasApiKeyState.value) {
            translateStatusState.value = "Set your API key in MindType Settings first."
            return
        }

        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val before = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
        val textToTranslate = selected.ifBlank { before }.trim()
        translateSourcePreviewState.value = textToTranslate

        if (textToTranslate.isBlank()) {
            translateStatusState.value = "Type or select text first."
            return
        }

        translatedOutputState.value = ""
        translateStatusState.value = null
        isTranslatingState.value = true

        keyboardScope.launch {
            val service = ensureAIServiceConnected()
            if (service == null) {
                isTranslatingState.value = false
                translateStatusState.value = "Unable to connect to AI service."
                return@launch
            }

            scheduleAIIdleUnbind()
            val prompt = "Translate the following text naturally into $targetLanguage. Return ONLY the translated text:\n\n$textToTranslate"

            try {
                service.generateText(
                    prompt,
                    "",
                    true,
                    object : IAICallback.Stub() {
                        override fun onTokenReceived(token: String) {
                            mainHandler.post {
                                translatedOutputState.value += token
                            }
                        }

                        override fun onError(message: String) {
                            mainHandler.post {
                                isTranslatingState.value = false
                                translateStatusState.value = message
                                scheduleAIIdleUnbind()
                            }
                        }

                        override fun onComplete() {
                            mainHandler.post {
                                isTranslatingState.value = false
                                scheduleAIIdleUnbind()
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                isTranslatingState.value = false
                translateStatusState.value = e.localizedMessage ?: "Translation failed"
            }
        }
    }

    private fun applyTranslationToEditor(translatedText: String) {
        val ic = currentInputConnection ?: return
        val cleanOutput = translatedText.trim()
        if (cleanOutput.isEmpty()) return

        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) {
            ic.commitText(cleanOutput, 1)
        } else {
            val before = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
            if (before.isNotEmpty()) {
                ic.deleteSurroundingText(before.length, 0)
            }
            ic.commitText(cleanOutput, 1)
        }
        translatedOutputState.value = ""
        updateSuggestions()
    }

    override fun onCreateInputView(): View {
        val rootLayout = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val composeView = ComposeView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            setViewTreeLifecycleOwner(this@CleverKeyboardService)
            setViewTreeViewModelStoreOwner(this@CleverKeyboardService)
            setViewTreeSavedStateRegistryOwner(this@CleverKeyboardService)

            setContent {
                var clipboardItems by remember { mutableStateOf<List<ClipboardItem>>(emptyList()) }
                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) {
                        AppDatabase.getDatabase(applicationContext)
                            .clipboardDao()
                            .getAllItems()
                    }.collect { items ->
                        clipboardItems = items
                    }
                }
                val keyboardSettings by settingsManager.settingsFlow.collectAsState()

                StyledKeyboardEngineUI(
                    keyboardSettings = keyboardSettings,
                    clipboardItems = clipboardItems,
                    hasApiKey = hasApiKeyState.value,
                    aiStatusMessage = aiStatusState.value,
                    selectedLanguage = targetLanguageState.value,
                    translateSourcePreview = translateSourcePreviewState.value,
                    translatedResult = translatedOutputState.value,
                    isTranslating = isTranslatingState.value,
                    translateStatusMessage = translateStatusState.value,
                    hasMicPermission = hasMicPermissionState.value,
                    isVoiceListening = isListeningState.value,
                    voiceRmsDb = voiceRmsState.floatValue,
                    voicePartialText = voicePartialTextState.value,
                    voiceErrorMessage = voiceErrorState.value,
                    onStartVoice = ::startVoiceListening,
                    onStopVoice = { stopVoiceListening(commitPending = true) },
                    onOpenAIDrawer = ::warmUpAIServiceOnDemand,
                    onOpenTranslate = ::prepareTranslatePanel,
                    onLanguageSelected = { lang ->
                        targetLanguageState.value = lang
                        apiKeyManager.saveTargetLanguage(lang)
                    },
                    onTranslateClick = ::executeTranslation,
                    onReplaceWithTranslation = ::applyTranslationToEditor,
                    onOpenSettings = ::openSettingsActivity,
                    onAITrigger = { prompt -> executeAITask(prompt) },
                    candidates = candidatesState.value,
                    onKeyPress = ::commitKey,
                    onCandidateSelected = ::handleCandidateClick,
                    onBackspace = {
                        performKeyFeedback(isDeleteOrSpace = true)
                        handleSingleBackspace()
                        updateSuggestions()
                    },
                    onDeleteWord = {
                        performKeyFeedback(isDeleteOrSpace = true)
                        handleDeleteWordByWord()
                        updateSuggestions()
                    },
                    onCursorMove = { steps -> moveCursorByOffset(steps) },
                    onEnter = {
                        performKeyFeedback(isDeleteOrSpace = true)
                        handleEnterAction()
                        updateSuggestions()
                    }
                )
            }
        }

        rootLayout.addView(composeView)

        window?.window?.decorView?.let { decorView ->
            decorView.setViewTreeLifecycleOwner(this)
            decorView.setViewTreeViewModelStoreOwner(this)
            decorView.setViewTreeSavedStateRegistryOwner(this)
        }

        return rootLayout
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        updateSuggestions()
    }

    private fun updateSuggestions() {
        val ic = currentInputConnection ?: return
        val textBeforeCursor = ic.getTextBeforeCursor(100, 0)?.toString().orEmpty()
        suggestionJob?.cancel()
        suggestionJob = keyboardScope.launch {
            if (textBeforeCursor.isNotEmpty() && !textBeforeCursor.last().isWhitespace()) {
                delay(SUGGESTION_DEBOUNCE_MS)
            }
            candidatesState.value = suggestionPipeline.processInput(textBeforeCursor)
        }
    }

    private fun handleCandidateClick(candidate: CandidateItem) {
        performKeyFeedback(isDeleteOrSpace = false)
        val ic = currentInputConnection ?: return
        val textBeforeCursor = ic.getTextBeforeCursor(100, 0)?.toString().orEmpty()

        when (candidate.type) {
            SuggestionType.WORD_COMPLETION -> {
                val tokens = TextNormalizer.splitWhitespace(textBeforeCursor)
                val lastToken = tokens.lastOrNull().orEmpty()

                ic.deleteSurroundingText(lastToken.length, 0)
                ic.commitText("${candidate.text} ", 1)

                val prevWord = tokens.getOrNull(tokens.size - 2)
                val twoWordsAgo = tokens.getOrNull(tokens.size - 3)
                suggestionPipeline.learn(prevWord, candidate.text, twoWordsAgo)
            }

            SuggestionType.NEXT_WORD_PREDICTION -> {
                ic.commitText("${candidate.text} ", 1)

                val tokens = TextNormalizer.splitWhitespace(textBeforeCursor)
                val lastWord = tokens.lastOrNull()
                val twoWordsAgo = tokens.getOrNull(tokens.size - 2)
                suggestionPipeline.learn(lastWord, candidate.text, twoWordsAgo)
            }

            SuggestionType.EMOJI -> {
                ic.commitText(candidate.text, 1)
            }
        }

        updateSuggestions()
    }

    private fun moveCursorByOffset(steps: Int) {
        val ic = currentInputConnection ?: return
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val count = kotlin.math.abs(steps)
        for (i in 0 until count) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    private fun handleSingleBackspace() {
        val ic = currentInputConnection ?: return
        val selectedText = ic.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun handleDeleteWordByWord() {
        val ic = currentInputConnection ?: return
        val selectedText = ic.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }

        val beforeText = ic.getTextBeforeCursor(100, 0)?.toString().orEmpty()
        if (beforeText.isEmpty()) return

        var idx = beforeText.length - 1
        val lastCh = beforeText[idx]
        when {
            lastCh.isWhitespace() -> while (idx >= 0 && beforeText[idx].isWhitespace()) idx--
            lastCh.isLetterOrDigit() || lastCh == '_' -> while (idx >= 0 && (beforeText[idx].isLetterOrDigit() || beforeText[idx] == '_')) idx--
            else -> idx--
        }
        val deleteLength = (beforeText.length - 1 - idx).coerceAtLeast(1)
        ic.deleteSurroundingText(deleteLength, 0)
    }

    private fun handleEnterAction() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo

        if (settingsManager.getSettings().autoCorrectEnabled) {
            applyAutoCorrectIfAvailable(trailingChar = null)
        }

        if (info != null && info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0) {
            when (val action = info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_DONE -> {
                    ic.performEditorAction(action)
                    return
                }
            }
        }
        ic.commitText("\n", 1)
    }

    private fun applyAutoCorrectIfAvailable(trailingChar: String?): Boolean {
        val ic = currentInputConnection ?: return false
        val textBeforeCursor = ic.getTextBeforeCursor(100, 0)?.toString().orEmpty()
        if (textBeforeCursor.isEmpty() || textBeforeCursor.last().isWhitespace()) return false

        val tokens = TextNormalizer.splitWhitespace(textBeforeCursor)
        val currentToken = tokens.lastOrNull().orEmpty()
        if (currentToken.length < 2) return false

        val topCompletion = candidatesState.value.firstOrNull {
            it.type == SuggestionType.WORD_COMPLETION
        } ?: return false

        val replacement = if (currentToken.all { it.isUpperCase() }) {
            topCompletion.text.uppercase()
        } else if (currentToken.first().isUpperCase()) {
            topCompletion.text.replaceFirstChar { it.uppercase() }
        } else {
            topCompletion.text
        }

        if (replacement == currentToken) return false

        ic.deleteSurroundingText(currentToken.length, 0)
        val suffix = trailingChar.orEmpty()
        ic.commitText("$replacement$suffix", 1)

        val prevWord = tokens.getOrNull(tokens.size - 2)
        val twoWordsAgo = tokens.getOrNull(tokens.size - 3)
        suggestionPipeline.learn(prevWord, replacement, twoWordsAgo)
        return true
    }

    private fun commitKey(text: String) {
        performKeyFeedback(isDeleteOrSpace = (text == " "))
        val ic = currentInputConnection ?: return

        if (text == " ") {
            if (settingsManager.getSettings().autoCorrectEnabled &&
                applyAutoCorrectIfAvailable(trailingChar = " ")
            ) {
                updateSuggestions()
                return
            }

            val textBeforeCursor = ic.getTextBeforeCursor(100, 0)?.toString().orEmpty()
            val tokens = TextNormalizer.splitWhitespace(textBeforeCursor)
            if (tokens.isNotEmpty()) {
                val lastWord = tokens.last()
                val prevWord = tokens.getOrNull(tokens.size - 2)
                val twoWordsAgo = tokens.getOrNull(tokens.size - 3)
                suggestionPipeline.learn(prevWord, lastWord, twoWordsAgo)
            }
        }

        ic.commitText(text, 1)
        updateSuggestions()
    }

    private fun executeAITask(promptPrefix: String) {
        hasApiKeyState.value = apiKeyManager.hasApiKey()
        if (!hasApiKeyState.value) {
            aiStatusState.value = "Set your API key in MindType Settings first."
            Toast.makeText(this, "Set your API key in MindType Settings", Toast.LENGTH_SHORT).show()
            openSettingsActivity()
            return
        }

        val ic = currentInputConnection ?: return
        val selectedText = ic.getSelectedText(0)?.toString()
        val textBefore = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
        val textToProcess = if (!selectedText.isNullOrEmpty()) selectedText else textBefore

        if (textToProcess.isBlank()) {
            aiStatusState.value = "Type or select some text first."
            Toast.makeText(this, "Type or select some text first", Toast.LENGTH_SHORT).show()
            return
        }

        aiStatusState.value = null

        keyboardScope.launch {
            val service = ensureAIServiceConnected()
            if (service == null) {
                aiStatusState.value = "Unable to connect to AI service."
                return@launch
            }

            scheduleAIIdleUnbind()

            try {
                service.generateText(
                    "$promptPrefix\n\n$textToProcess",
                    "",
                    true,
                    object : IAICallback.Stub() {
                        private var firstToken = true

                        override fun onTokenReceived(token: String) {
                            mainHandler.post {
                                if (firstToken) {
                                    if (!selectedText.isNullOrEmpty()) {
                                        ic.commitText("", 1)
                                    } else {
                                        ic.deleteSurroundingText(textBefore.length, 0)
                                    }
                                    firstToken = false
                                }
                                ic.commitText(token, 1)
                            }
                        }

                        override fun onError(message: String) {
                            mainHandler.post {
                                aiStatusState.value = message
                                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                                scheduleAIIdleUnbind()
                            }
                        }

                        override fun onComplete() {
                            mainHandler.post {
                                aiStatusState.value = null
                                updateSuggestions()
                                scheduleAIIdleUnbind()
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                aiStatusState.value = e.localizedMessage ?: "Failed to reach AI service"
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        hasApiKeyState.value = apiKeyManager.hasApiKey()
        hasMicPermissionState.value = checkMicPermission()
        updateSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        suggestionJob?.cancel()
        stopVoiceListening(commitPending = true)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    override fun onDestroy() {
        super.onDestroy()
        suggestionJob?.cancel()
        stopVoiceListening(commitPending = false)
        clipboardHelper.stopListening()
        settingsManager.close()
        suggestionPipeline.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        unbindAIEngineService()
        keyboardScope.cancel()
    }

    companion object {
        private const val AI_IDLE_UNBIND_MS = 120_000L
        private const val SUGGESTION_DEBOUNCE_MS = 18L
    }
}

@Composable
fun StyledKeyboardEngineUI(
    keyboardSettings: KeyboardSettings,
    clipboardItems: List<ClipboardItem>,
    hasApiKey: Boolean,
    aiStatusMessage: String?,
    selectedLanguage: String,
    translateSourcePreview: String,
    translatedResult: String,
    isTranslating: Boolean,
    translateStatusMessage: String?,
    hasMicPermission: Boolean,
    isVoiceListening: Boolean,
    voiceRmsDb: Float,
    voicePartialText: String,
    voiceErrorMessage: String?,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onOpenAIDrawer: () -> Unit,
    onOpenTranslate: () -> Unit,
    onLanguageSelected: (String) -> Unit,
    onTranslateClick: (String) -> Unit,
    onReplaceWithTranslation: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onAITrigger: (String) -> Unit,
    onKeyPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onDeleteWord: () -> Unit,
    onCursorMove: (Int) -> Unit,
    onEnter: () -> Unit,
    candidates: List<CandidateItem>,
    onCandidateSelected: (CandidateItem) -> Unit
) {
    var page by remember { mutableStateOf(KeyboardPage.QWERTY) }
    var shiftState by remember { mutableStateOf(ShiftState.LOWER) }
    var lastShiftTapTime by remember { mutableLongStateOf(0L) }
    var isTrackpadActive by remember { mutableStateOf(false) }

    val isImageMode = keyboardSettings.isImageMode
    val bgColor = if (isImageMode) Color.Transparent else Color(keyboardSettings.backgroundColor)
    val keyColor = if (isImageMode) Color.Transparent else Color(keyboardSettings.keyColor)
    val specialKeyColor = if (isImageMode) Color.Transparent else Color(keyboardSettings.specialKeyColor)
    val letterColor = Color(keyboardSettings.letterColor)

    val suggestionBarBgColor = if (isImageMode) Color.Transparent else bgColor
    val suggestionChipBgColor = if (isImageMode) Color.Transparent else keyColor

    var bgBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(
        keyboardSettings.backgroundImagePath,
        keyboardSettings.backgroundImageTimestamp
    ) {
        val path = keyboardSettings.backgroundImagePath
        bgBitmap = if (path != null) {
            withContext(Dispatchers.IO) {
                val file = File(path)
                if (file.exists()) {
                    BitmapFactory.decodeFile(path)?.asImageBitmap()
                } else {
                    null
                }
            }
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isImageMode && bgBitmap != null) Color.Black else Color(keyboardSettings.backgroundColor))
    ) {
        val activeBitmap = bgBitmap
        if (isImageMode && activeBitmap != null) {
            Image(
                bitmap = activeBitmap,
                contentDescription = "Keyboard Background",
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = keyboardSettings.backgroundOverlayAlpha))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BlueIconBadge("✨") {
                    isTrackpadActive = false
                    if (isVoiceListening) onStopVoice()
                    onOpenAIDrawer()
                    page = KeyboardPage.AI
                }
                BlueIconBadge("📝") { onAITrigger("Rephrase and improve the flow of this text:") }
                BlueIconBadge("🤖") { onAITrigger("Answer or respond concisely to this:") }
                BlueIconBadge("📋") {
                    isTrackpadActive = false
                    if (isVoiceListening) onStopVoice()
                    page = KeyboardPage.CLIPBOARD
                }
                BlueIconBadge("文A") {
                    isTrackpadActive = false
                    if (isVoiceListening) onStopVoice()
                    onOpenTranslate()
                    page = KeyboardPage.TRANSLATE
                }

                Spacer(modifier = Modifier.width(8.dp))
                Text("|", color = letterColor.copy(alpha = 0.35f), fontSize = 18.sp)
                Spacer(modifier = Modifier.width(8.dp))

                IconButton(onClick = {
                    isTrackpadActive = false
                    if (isVoiceListening) onStopVoice()
                    page = KeyboardPage.EMOJI
                }) {
                    Text("😀", fontSize = 20.sp)
                }
                IconButton(onClick = onOpenSettings) {
                    Text("•••", color = letterColor, fontSize = 16.sp)
                }
                IconButton(onClick = {
                    isTrackpadActive = false
                    if (page == KeyboardPage.VOICE && isVoiceListening) {
                        onStopVoice()
                    } else {
                        page = KeyboardPage.VOICE
                        onStartVoice()
                    }
                }) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = "Voice",
                        tint = if (isVoiceListening) Color(0xFFE53935) else Color(0xFF536DFE)
                    )
                }
            }

            val isTypingPage = page == KeyboardPage.QWERTY ||
                    page == KeyboardPage.SYMBOLS_PRIMARY ||
                    page == KeyboardPage.SYMBOLS_SECONDARY

            if (isTypingPage) {
                SuggestionBar(
                    candidates = candidates,
                    onCandidateSelected = onCandidateSelected,
                    containerColor = suggestionBarBgColor,
                    chipColor = suggestionChipBgColor,
                    textColor = letterColor
                )
                Spacer(modifier = Modifier.height(4.dp))
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                val keyAlpha = if (isTrackpadActive) 0.15f else 1.0f

                Column(modifier = Modifier.alpha(keyAlpha)) {
                    when (page) {
                        KeyboardPage.AI -> {
                            AIDrawerLayout(
                                hasApiKey = hasApiKey,
                                aiStatusMessage = aiStatusMessage,
                                onOpenSettings = onOpenSettings,
                                onPromptSelect = { promptPrefix ->
                                    onAITrigger(promptPrefix)
                                    page = KeyboardPage.QWERTY
                                },
                                onCustomPromptSubmit = { customPrompt ->
                                    onAITrigger(customPrompt)
                                    page = KeyboardPage.QWERTY
                                },
                                onBackToQwerty = { page = KeyboardPage.QWERTY }
                            )
                        }
                        KeyboardPage.TRANSLATE -> {
                            TranslateDrawerLayout(
                                hasApiKey = hasApiKey,
                                selectedLanguage = selectedLanguage,
                                sourceTextPreview = translateSourcePreview,
                                translatedResult = translatedResult,
                                isTranslating = isTranslating,
                                statusMessage = translateStatusMessage,
                                onLanguageSelected = onLanguageSelected,
                                onTranslateClick = onTranslateClick,
                                onReplaceWithTranslation = { translated ->
                                    onReplaceWithTranslation(translated)
                                    page = KeyboardPage.QWERTY
                                },
                                onOpenSettings = onOpenSettings,
                                onBackToQwerty = { page = KeyboardPage.QWERTY }
                            )
                        }
                        KeyboardPage.VOICE -> {
                            VoiceInputDrawerLayout(
                                hasMicPermission = hasMicPermission,
                                isListening = isVoiceListening,
                                rmsDb = voiceRmsDb,
                                partialText = voicePartialText,
                                errorMessage = voiceErrorMessage,
                                onToggleListening = {
                                    if (isVoiceListening) onStopVoice() else onStartVoice()
                                },
                                onRequestPermission = onOpenSettings,
                                onBackToQwerty = {
                                    onStopVoice()
                                    page = KeyboardPage.QWERTY
                                }
                            )
                        }
                        KeyboardPage.QWERTY -> {
                            QwertyLayout(
                                shiftState = shiftState,
                                keyColor = keyColor,
                                specialKeyColor = specialKeyColor,
                                letterColor = letterColor,
                                onKeyInput = { char ->
                                    onKeyPress(char)
                                    if (shiftState == ShiftState.SHIFT_ONCE) shiftState = ShiftState.LOWER
                                },
                                onShiftClick = {
                                    val currentTime = System.currentTimeMillis()
                                    shiftState = if (currentTime - lastShiftTapTime < 300) {
                                        ShiftState.CAPS_LOCK
                                    } else {
                                        when (shiftState) {
                                            ShiftState.LOWER -> ShiftState.SHIFT_ONCE
                                            ShiftState.SHIFT_ONCE, ShiftState.CAPS_LOCK -> ShiftState.LOWER
                                        }
                                    }
                                    lastShiftTapTime = currentTime
                                },
                                onBackspace = onBackspace,
                                onDeleteWord = onDeleteWord,
                                onModeToggle = {
                                    isTrackpadActive = false
                                    page = KeyboardPage.SYMBOLS_PRIMARY
                                },
                                onEnter = onEnter,
                                onTrackpadStateChange = { active -> isTrackpadActive = active },
                                onCursorMove = onCursorMove
                            )
                        }
                        KeyboardPage.SYMBOLS_PRIMARY -> {
                            PrimarySymbolsLayout(
                                keyColor = keyColor,
                                specialKeyColor = specialKeyColor,
                                letterColor = letterColor,
                                onKeyInput = { char -> onKeyPress(char) },
                                onBackspace = onBackspace,
                                onDeleteWord = onDeleteWord,
                                onSwitchToQwerty = {
                                    isTrackpadActive = false
                                    page = KeyboardPage.QWERTY
                                },
                                onSwitchToSecondary = {
                                    isTrackpadActive = false
                                    page = KeyboardPage.SYMBOLS_SECONDARY
                                },
                                onEnter = onEnter,
                                onTrackpadStateChange = { active -> isTrackpadActive = active },
                                onCursorMove = onCursorMove
                            )
                        }
                        KeyboardPage.SYMBOLS_SECONDARY -> {
                            SecondarySymbolsLayout(
                                keyColor = keyColor,
                                specialKeyColor = specialKeyColor,
                                letterColor = letterColor,
                                onKeyInput = { char -> onKeyPress(char) },
                                onBackspace = onBackspace,
                                onDeleteWord = onDeleteWord,
                                onSwitchToQwerty = {
                                    isTrackpadActive = false
                                    page = KeyboardPage.QWERTY
                                },
                                onSwitchToPrimary = {
                                    isTrackpadActive = false
                                    page = KeyboardPage.SYMBOLS_PRIMARY
                                },
                                onEnter = onEnter,
                                onTrackpadStateChange = { active -> isTrackpadActive = active },
                                onCursorMove = onCursorMove
                            )
                        }
                        KeyboardPage.EMOJI -> {
                            GoogleEmojiPickerLayout(
                                onEmojiClick = { emoji -> onKeyPress(emoji) },
                                onBackToQwerty = { page = KeyboardPage.QWERTY }
                            )
                        }
                        KeyboardPage.CLIPBOARD -> {
                            val coroutineScope = rememberCoroutineScope()
                            val context = LocalContext.current
                            val dao = remember(context) { AppDatabase.getDatabase(context).clipboardDao() }

                            ClipboardDrawerLayout(
                                items = clipboardItems,
                                onItemClick = { text ->
                                    onKeyPress(text)
                                    page = KeyboardPage.QWERTY
                                },
                                onTogglePin = { item ->
                                    coroutineScope.launch(Dispatchers.IO) {
                                        dao.updateItem(item.copy(isPinned = !item.isPinned))
                                    }
                                },
                                onDeleteItem = { item ->
                                    coroutineScope.launch(Dispatchers.IO) {
                                        dao.deleteItem(item)
                                    }
                                },
                                onClearAllUnpinned = {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        dao.clearUnpinned()
                                    }
                                },
                                onBackToQwerty = { page = KeyboardPage.QWERTY }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ClipboardDrawerLayout(
    items: List<ClipboardItem>,
    onItemClick: (String) -> Unit,
    onTogglePin: (ClipboardItem) -> Unit,
    onDeleteItem: (ClipboardItem) -> Unit,
    onClearAllUnpinned: () -> Unit,
    onBackToQwerty: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .padding(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBackToQwerty,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF26262E)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text("← ABC", color = Color.White, fontSize = 13.sp)
            }

            Text("Clipboard History", color = Color.LightGray, fontSize = 13.sp)

            if (items.any { !it.isPinned }) {
                TextButton(onClick = onClearAllUnpinned) {
                    Text("Clear All", color = Color(0xFFFF5252), fontSize = 12.sp)
                }
            } else {
                Spacer(modifier = Modifier.width(48.dp))
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        if (items.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Clipboard is empty.\nCopied text will automatically appear here.",
                    color = Color.Gray,
                    fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items, key = { it.id }) { item ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (item.isPinned) Color(0xFF232B3E) else Color(0xFF1E1E24),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onItemClick(item.content) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.content,
                                color = Color.White,
                                fontSize = 14.sp,
                                maxLines = 2,
                                modifier = Modifier.weight(1f)
                            )

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onTogglePin(item) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Text(
                                        text = if (item.isPinned) "📌" else "📍",
                                        fontSize = 14.sp
                                    )
                                }

                                IconButton(
                                    onClick = { onDeleteItem(item) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Text(text = "🗑️", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QwertyLayout(
    shiftState: ShiftState,
    keyColor: Color,
    specialKeyColor: Color,
    letterColor: Color,
    onKeyInput: (String) -> Unit,
    onShiftClick: () -> Unit,
    onBackspace: () -> Unit,
    onDeleteWord: () -> Unit,
    onModeToggle: () -> Unit,
    onEnter: () -> Unit,
    onTrackpadStateChange: (Boolean) -> Unit,
    onCursorMove: (Int) -> Unit
) {
    val isUppercase = shiftState != ShiftState.LOWER

    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            NUMBER_ROW.forEach { num ->
                KeyTile(
                    text = num,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(num) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            val row = if (isUppercase) QWERTY_ROW_1_UPPER else QWERTY_ROW_1_LOWER
            row.forEach { key ->
                KeyTile(
                    text = key,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(key) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            Spacer(modifier = Modifier.weight(0.5f))
            val row = if (isUppercase) QWERTY_ROW_2_UPPER else QWERTY_ROW_2_LOWER
            row.forEach { key ->
                KeyTile(
                    text = key,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(key) }
            }
            Spacer(modifier = Modifier.weight(0.5f))
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = when (shiftState) {
                    ShiftState.LOWER -> "⌃"
                    ShiftState.SHIFT_ONCE -> "⇧"
                    ShiftState.CAPS_LOCK -> "⇪"
                },
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onShiftClick() }

            val row = if (isUppercase) QWERTY_ROW_3_UPPER else QWERTY_ROW_3_LOWER
            row.forEach { key ->
                KeyTile(
                    text = key,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(key) }
            }

            RepeatingDeleteKey(
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor,
                onClick = onBackspace,
                onLongPressRepeat = onDeleteWord
            )
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = "?123",
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onModeToggle() }
            KeyTile(
                text = ",",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput(",") }

            SpacebarTrackpadKey(
                modifier = Modifier.weight(4.5f),
                label = "English (United States)",
                containerColor = keyColor,
                labelColor = letterColor.copy(alpha = 0.65f),
                onSpaceClick = { onKeyInput(" ") },
                onTrackpadActivate = { onTrackpadStateChange(true) },
                onTrackpadDeactivate = { onTrackpadStateChange(false) },
                onCursorMove = onCursorMove
            )

            KeyTile(
                text = ".",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput(".") }
            KeyTile(
                text = "↵",
                modifier = Modifier.weight(1.5f),
                containerColor = if (keyColor == Color.Transparent) Color.Transparent else Color(0xFF536DFE),
                contentColor = if (keyColor == Color.Transparent) letterColor else Color.White
            ) { onEnter() }
        }
    }
}

@Composable
fun PrimarySymbolsLayout(
    keyColor: Color,
    specialKeyColor: Color,
    letterColor: Color,
    onKeyInput: (String) -> Unit,
    onBackspace: () -> Unit,
    onDeleteWord: () -> Unit,
    onSwitchToQwerty: () -> Unit,
    onSwitchToSecondary: () -> Unit,
    onEnter: () -> Unit,
    onTrackpadStateChange: (Boolean) -> Unit,
    onCursorMove: (Int) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            NUMBER_ROW.forEach { num ->
                KeyTile(
                    text = num,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(num) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            PRIMARY_SYM_ROW_2.forEach { sym ->
                KeyTile(
                    text = sym,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(sym) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = "=\\<",
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onSwitchToSecondary() }

            PRIMARY_SYM_ROW_3.forEach { sym ->
                KeyTile(
                    text = sym,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(sym) }
            }

            RepeatingDeleteKey(
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor,
                onClick = onBackspace,
                onLongPressRepeat = onDeleteWord
            )
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = "ABC",
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onSwitchToQwerty() }
            KeyTile(
                text = ",",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput(",") }
            KeyTile(
                text = "_",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput("_") }

            SpacebarTrackpadKey(
                modifier = Modifier.weight(3.5f),
                label = "",
                containerColor = keyColor,
                labelColor = letterColor.copy(alpha = 0.65f),
                onSpaceClick = { onKeyInput(" ") },
                onTrackpadActivate = { onTrackpadStateChange(true) },
                onTrackpadDeactivate = { onTrackpadStateChange(false) },
                onCursorMove = onCursorMove
            )

            KeyTile(
                text = ".",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput(".") }
            KeyTile(
                text = "↵",
                modifier = Modifier.weight(1.5f),
                containerColor = if (keyColor == Color.Transparent) Color.Transparent else Color(0xFF536DFE),
                contentColor = if (keyColor == Color.Transparent) letterColor else Color.White
            ) { onEnter() }
        }
    }
}

@Composable
fun SecondarySymbolsLayout(
    keyColor: Color,
    specialKeyColor: Color,
    letterColor: Color,
    onKeyInput: (String) -> Unit,
    onBackspace: () -> Unit,
    onDeleteWord: () -> Unit,
    onSwitchToQwerty: () -> Unit,
    onSwitchToPrimary: () -> Unit,
    onEnter: () -> Unit,
    onTrackpadStateChange: (Boolean) -> Unit,
    onCursorMove: (Int) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            SECONDARY_SYM_ROW_1.forEach { sym ->
                KeyTile(
                    text = sym,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(sym) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            SECONDARY_SYM_ROW_2.forEach { sym ->
                KeyTile(
                    text = sym,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(sym) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = "?123",
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onSwitchToPrimary() }

            SECONDARY_SYM_ROW_3.forEach { sym ->
                KeyTile(
                    text = sym,
                    modifier = Modifier.weight(1f),
                    containerColor = keyColor,
                    contentColor = letterColor
                ) { onKeyInput(sym) }
            }

            RepeatingDeleteKey(
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor,
                onClick = onBackspace,
                onLongPressRepeat = onDeleteWord
            )
        }
        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            KeyTile(
                text = "ABC",
                modifier = Modifier.weight(1.5f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onSwitchToQwerty() }
            KeyTile(
                text = "<",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput("<") }
            KeyTile(
                text = "12\n34",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onSwitchToPrimary() }

            SpacebarTrackpadKey(
                modifier = Modifier.weight(3.5f),
                label = "",
                containerColor = keyColor,
                labelColor = letterColor.copy(alpha = 0.65f),
                onSpaceClick = { onKeyInput(" ") },
                onTrackpadActivate = { onTrackpadStateChange(true) },
                onTrackpadDeactivate = { onTrackpadStateChange(false) },
                onCursorMove = onCursorMove
            )

            KeyTile(
                text = ">",
                modifier = Modifier.weight(1f),
                containerColor = specialKeyColor,
                contentColor = letterColor
            ) { onKeyInput(">") }
            KeyTile(
                text = "↵",
                modifier = Modifier.weight(1.5f),
                containerColor = if (keyColor == Color.Transparent) Color.Transparent else Color(0xFF536DFE),
                contentColor = if (keyColor == Color.Transparent) letterColor else Color.White
            ) { onEnter() }
        }
    }
}

private val NUMBER_ROW = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
private val QWERTY_ROW_1_UPPER = listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
private val QWERTY_ROW_1_LOWER = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
private val QWERTY_ROW_2_UPPER = listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
private val QWERTY_ROW_2_LOWER = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
private val QWERTY_ROW_3_UPPER = listOf("Z", "X", "C", "V", "B", "N", "M")
private val QWERTY_ROW_3_LOWER = listOf("z", "x", "c", "v", "b", "n", "m")

private val PRIMARY_SYM_ROW_2 = listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/")
private val PRIMARY_SYM_ROW_3 = listOf("*", "\"", "'", ":", ";", "!", "?")

private val SECONDARY_SYM_ROW_1 = listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "Δ")
private val SECONDARY_SYM_ROW_2 = listOf("¥", "£", "€", "¢", "^", "°", "=", "{", "}", "\\")
private val SECONDARY_SYM_ROW_3 = listOf("_", "©", "®", "™", "✓", "[", "]")

@Composable
fun BlueIconBadge(iconSymbol: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF2C3180),
        modifier = Modifier
            .padding(end = 8.dp)
            .size(36.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = iconSymbol, color = Color.White, fontSize = 16.sp)
        }
    }
}

@Composable
fun KeyTile(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFF1E1E24),
    contentColor: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .padding(horizontal = 2.dp)
            .height(48.dp)
            .background(containerColor, RoundedCornerShape(10.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = contentColor, fontSize = 16.sp)
    }
}

@Suppress("SpellCheckingInspection")
@Composable
fun SpacebarTrackpadKey(
    modifier: Modifier = Modifier,
    label: String,
    containerColor: Color = Color(0xFF1E1E24),
    labelColor: Color = Color.Gray,
    onSpaceClick: () -> Unit,
    onTrackpadActivate: () -> Unit,
    onTrackpadDeactivate: () -> Unit,
    onCursorMove: (Int) -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .padding(horizontal = 2.dp)
            .height(48.dp)
            .background(containerColor, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                var totalDragX = 0f
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        totalDragX = 0f
                        onTrackpadActivate()
                    },
                    onDragEnd = {
                        isDragging = false
                        onTrackpadDeactivate()
                    },
                    onDragCancel = {
                        isDragging = false
                        onTrackpadDeactivate()
                    }
                ) { change, dragAmount ->
                    change.consume()
                    totalDragX += dragAmount.x
                    if (totalDragX > 20f) {
                        onCursorMove(1)
                        totalDragX = 0f
                    } else if (totalDragX < -20f) {
                        onCursorMove(-1)
                        totalDragX = 0f
                    }
                }
            }
            .clickable {
                if (!isDragging) onSpaceClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = labelColor, fontSize = 12.sp)
    }
}

@Composable
fun RepeatingDeleteKey(
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFF26262E),
    contentColor: Color = Color.White,
    onClick: () -> Unit,
    onLongPressRepeat: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }

    LaunchedEffect(isPressed) {
        if (isPressed) {
            delay(350)
            while (isPressed) {
                onLongPressRepeat()
                delay(120)
            }
        }
    }

    Box(
        modifier = modifier
            .padding(horizontal = 2.dp)
            .height(48.dp)
            .background(containerColor, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = { onClick() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(text = "⌫", color = contentColor, fontSize = 18.sp)
    }
}