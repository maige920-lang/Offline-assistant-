package com.example.offlineassistant

import android.Manifest
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Compose front end for the local assistant. Android's SpeechRecognizer may use an installed
 * on-device recognition service; it is not guaranteed offline on every device. For a strict
 * offline build, replace createRecognizer() with the Vosk recognizer/model integration and ship
 * the model in app/src/main/assets/model.
 */
class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private val logLines = mutableStateListOf<String>()
    private var listening by mutableStateOf(false)
    private lateinit var router: VoiceCommandRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        router = VoiceCommandRouter { result ->
            log("${result.message}${if (result.requiresConfirmation) " (confirmation required)" else ""}")
            speak(result.spokenResponse)
        }
        setContent {
            MaterialTheme {
                AssistantScreen(
                    logs = logLines,
                    listening = listening,
                    onListen = { beginListening() },
                    onStop = { stopListening() },
                    onOpenAdmin = { openAdminActivation() },
                    onOpenAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    onOpenShizuku = { openShizuku() },
                    status = { setupStatuses() }
                )
            }
        }
        requestMicIfNeeded()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) tts?.language = Locale.US
    }

    private fun requestMicIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
    }

    private fun beginListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestMicIfNeeded(); log("Microphone permission is required."); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            log("No speech recognition service is installed. Install a local engine/model."); return
        }
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) { listening = true; log("Listening…") }
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() { listening = false }
                        override fun onError(error: Int) { listening = false; log("Speech recognition error: $error") }
                        override fun onResults(results: Bundle?) {
                            listening = false
                            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                            if (!words.isNullOrBlank()) {
                                log("Heard: $words")
                                router.route(words)
                            }
                        }
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                // A recognition service may honor this hint, but Android does not guarantee it.
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            listening = false
            log("Could not start speech recognition: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    private fun stopListening() {
        speechRecognizer?.stopListening()
        listening = false
    }

    private fun setupStatuses(): List<Pair<String, Boolean>> {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(this, AssistantDeviceAdminReceiver::class.java)
        val accessibilityEnabled = try {
            Settings.Secure.getInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED) == 1 &&
                Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                    ?.contains(packageName, ignoreCase = true) == true
        } catch (_: Exception) { false }
        val shizukuReady = try { rikka.shizuku.Shizuku.pingBinder() } catch (_: Exception) { false }
        return listOf(
            "Microphone permission" to (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
            "Contacts permission" to (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED),
            "Device Admin" to dpm.isAdminActive(admin),
            "Device Owner" to dpm.isDeviceOwnerApp(packageName),
            "Accessibility service" to accessibilityEnabled,
            "Shizuku available" to shizukuReady
        )
    }

    private fun openAdminActivation() {
        val component = ComponentName(this, AssistantDeviceAdminReceiver::class.java)
        startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component))
    }

    private fun openShizuku() {
        try { startActivity(Intent("moe.shizuku.manager.action.MAIN")) }
        catch (_: Exception) { log("Shizuku Manager is not installed.") }
    }

    private fun speak(text: String) {
        if (text.isNotBlank()) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "assistant_reply")
    }

    private fun log(text: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logLines.add(0, "$time  $text")
        while (logLines.size > 100) logLines.removeAt(logLines.lastIndex)
    }

    override fun onDestroy() {
        speechRecognizer?.destroy(); speechRecognizer = null
        tts?.stop(); tts?.shutdown(); tts = null
        super.onDestroy()
    }

    @Composable
    private fun AssistantScreen(
        logs: List<String>, listening: Boolean, onListen: () -> Unit, onStop: () -> Unit,
        onOpenAdmin: () -> Unit, onOpenAccessibility: () -> Unit, onOpenShizuku: () -> Unit,
        status: () -> List<Pair<String, Boolean>>
    ) {
        var statuses by remember { mutableStateOf(status()) }
        var showConfirm by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<VoiceCommandRouter.Result?>(null) }
        var secondsLeft by remember { mutableIntStateOf(10) }
        LaunchedEffect(showConfirm) {
            if (showConfirm) {
                secondsLeft = 10
                while (secondsLeft > 0 && showConfirm) { kotlinx.coroutines.delay(1_000); secondsLeft-- }
                if (showConfirm) { showConfirm = false; pending = null }
            }
        }
        Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Offline Voice Assistant", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Setup checklist", style = MaterialTheme.typography.titleMedium)
                    statuses.forEach { (name, ok) -> Text("${if (ok) "✓" else "○"}  $name") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onOpenAdmin() }) { Text("Device Admin") }
                        TextButton(onClick = { onOpenAccessibility() }) { Text("Accessibility") }
                        TextButton(onClick = { onOpenShizuku() }) { Text("Shizuku") }
                        TextButton(onClick = { statuses = status() }) { Text("Refresh") }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = { if (listening) onStop() else onListen() }, modifier = Modifier.size(150.dp)) {
                Text(if (listening) "STOP" else "TAP TO\nSPEAK")
            }
            Text(if (listening) "Listening" else "Push to talk")
            Spacer(Modifier.height(12.dp))
            Text("Command log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Start))
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) { items(logs) { Text(it, Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall) } }
        }
        if (showConfirm && pending != null) {
            AlertDialog(
                onDismissRequest = { showConfirm = false; pending = null },
                title = { Text("Confirm sensitive action") },
                text = { Text("${pending!!.message}\n\nThis action is sensitive. Confirm within $secondsLeft seconds or it will be cancelled.") },
                confirmButton = { TextButton(onClick = { pending?.let { router.confirm(it) }; pending = null; showConfirm = false }) { Text("Confirm") } },
                dismissButton = { TextButton(onClick = { pending = null; showConfirm = false }) { Text("Cancel") } }
            )
        }
    }

    companion object { private const val REQUEST_MIC = 1001 }
}
