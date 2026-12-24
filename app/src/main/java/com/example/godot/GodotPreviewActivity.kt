package com.example.godot

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.example.data.ConsoleLogEntry
import com.example.data.LogLevel
import com.example.data.PreviewOrientationMode
import com.example.data.ProjectRepository
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.theme.GDScriptPadTheme
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotFragment
import org.godotengine.godot.GodotHost
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withContext

/**
 * Full-screen embedded Godot runtime host running in an isolated `:godot` process.
 * Renders only the game viewport plus a minimal floating translucent pill overlay
 * (Stop, Back to Editor, collapsible Console drawer).
 */
class GodotPreviewActivity : FragmentActivity(), GodotHost {

    companion object {
        const val EXTRA_PREVIEW_ORIENTATION = "extra_godot_preview_orientation"
        private const val TAG = "GodotPreview"
        private const val STATE_PROJECT_PATH = "state_project_path"
        private const val STATE_PROJECT_NAME = "state_project_name"
        private const val STATE_RUNTIME_PACK_PATH = "state_runtime_pack_path"
        private const val STATE_PREVIEW_ORIENTATION = "state_preview_orientation"
        private const val STARTUP_TIMEOUT_MS = 18_000L
        private const val STOP_KILL_DELAY_MS = 150L

        private val projectOrientationRegex = Regex(
            """(?m)^\s*(?:(?:display/)?window/|screen/)?handheld/orientation\s*=\s*"?([A-Za-z0-9_]+)"?\s*$""",
        )

        internal fun parseProjectOrientation(projectGodotContent: String?): Int? {
            if (projectGodotContent.isNullOrBlank()) return null
            val raw = projectOrientationRegex.find(projectGodotContent)
                ?.groupValues?.get(1)
                ?.lowercase()
                ?: return null
            return when (raw) {
                "0", "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                "1", "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                "2", "reverse_landscape" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                "3", "reverse_portrait" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                "4", "sensor_landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                "5", "sensor_portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                "6", "sensor" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                else -> null
            }
        }

        internal fun resolveRequestedOrientation(
            mode: PreviewOrientationMode,
            projectGodotContent: String? = null,
            requestedByRuntime: Int? = null,
        ): Int = when (mode) {
            PreviewOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            PreviewOrientationMode.AUTO_ROTATE -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            PreviewOrientationMode.FOLLOW_PROJECT ->
                requestedByRuntime
                    ?: parseProjectOrientation(projectGodotContent)
                    ?: ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private var godotFragment: GodotFragment? = null
    private var projectPath: String = ""
    private var projectName: String = "Godot Preview"
    private var previewOrientationMode: PreviewOrientationMode = PreviewOrientationMode.PORTRAIT
    private var previousRequestedOrientation: Int? = null
    private var projectGodotText: String? = null
    private var loggedOrientationOverride = false
    @Volatile
    private var runtimePackPath: String? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var logJob: Job? = null
    private var timeoutJob: Job? = null
    @Volatile
    private var logcatProcess: java.lang.Process? = null
    private val isStopping = AtomicBoolean(false)

    private val logsFlow = MutableStateFlow<List<ConsoleLogEntry>>(emptyList())
    private val isLoadingFlow = MutableStateFlow(true)
    private val startupTimedOutFlow = MutableStateFlow(false)
    private val errorMessageFlow = MutableStateFlow<String?>(null)

    private val fragmentContainerId = View.generateViewId()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        projectPath = savedInstanceState?.getString(STATE_PROJECT_PATH)
            ?.takeIf { it.isNotBlank() }
            ?: intent?.getStringExtra(GodotRuntimeManager.EXTRA_PROJECT_PATH).orEmpty()
        projectName = savedInstanceState?.getString(STATE_PROJECT_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: intent?.getStringExtra(GodotRuntimeManager.EXTRA_PROJECT_NAME)
            ?: "Godot Preview"
        previewOrientationMode = PreviewOrientationMode.fromId(
            savedInstanceState?.getString(STATE_PREVIEW_ORIENTATION)
                ?: intent?.getStringExtra(EXTRA_PREVIEW_ORIENTATION),
        )
        runtimePackPath = savedInstanceState?.getString(STATE_RUNTIME_PACK_PATH)
            ?.takeIf { it.isNotBlank() }

        previousRequestedOrientation = super.getRequestedOrientation()
        val projectGodotFile = File(projectPath, "project.godot")
        projectGodotText = if (projectGodotFile.isFile) {
            runCatching { projectGodotFile.readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        applyPreviewOrientation()

        GodotRuntimeManager.clearRunLog(this)
        addLog(
            LogLevel.INFO,
            "Runner",
            "Launching '$projectName' from '$projectPath' (project.godot exists=${projectGodotFile.exists()}, bytes=${if (projectGodotFile.exists()) projectGodotFile.length() else 0}, orientation=${previewOrientationMode.id})",
        )
        addLog(
            LogLevel.INFO,
            "Runner",
            "Embedded AAR: ${GodotRuntimeManager.EMBEDDED_GODOT_AAR_COORDINATE} (template_release; renderer forced to gl_compatibility)",
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                stopAndReturnToEditor()
            }
        })

        // Root view layering GodotFragment below the Compose pill overlay
        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.parseColor("#0B0E14"))
        }

        val godotContainer = FrameLayout(this).apply {
            id = fragmentContainerId
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(godotContainer)

        val overlayView = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            setContent {
                GDScriptPadTheme {
                    val logs by logsFlow.collectAsState()
                    val isLoading by isLoadingFlow.collectAsState()
                    val startupTimedOut by startupTimedOutFlow.collectAsState()
                    val errorMsg by errorMessageFlow.collectAsState()
                    GodotPreviewOverlay(
                        projectName = projectName,
                        isLoading = isLoading,
                        startupTimedOut = startupTimedOut,
                        errorMessage = errorMsg,
                        logs = logs,
                        onClearLogs = { logsFlow.value = emptyList() },
                        onStop = { stopAndReturnToEditor() },
                        onBackToEditor = { stopAndReturnToEditor() },
                    )
                }
            }
        }
        root.addView(overlayView)
        setContentView(root)

        startLogcatCapture()
        mountGodotRuntime(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PROJECT_PATH, projectPath)
        outState.putString(STATE_PROJECT_NAME, projectName)
        outState.putString(STATE_PREVIEW_ORIENTATION, previewOrientationMode.id)
        runtimePackPath?.let { outState.putString(STATE_RUNTIME_PACK_PATH, it) }
        super.onSaveInstanceState(outState)
    }

    private fun applyPreviewOrientation() {
        val target = resolveRequestedOrientation(previewOrientationMode, projectGodotText)
        super.setRequestedOrientation(target)
    }

    override fun setRequestedOrientation(requestedOrientation: Int) {
        val effective = resolveRequestedOrientation(
            mode = previewOrientationMode,
            projectGodotContent = projectGodotText,
            requestedByRuntime = requestedOrientation,
        )
        if (effective != requestedOrientation && !loggedOrientationOverride) {
            loggedOrientationOverride = true
            addLog(
                LogLevel.INFO,
                "Runner",
                "Kept preview orientation locked (${previewOrientationMode.label}); ignored runtime orientation request ($requestedOrientation).",
            )
        }
        super.setRequestedOrientation(effective)
    }

    private fun restorePreviousOrientation() {
        val prev = previousRequestedOrientation ?: return
        super.setRequestedOrientation(prev)
    }

    private fun mountGodotRuntime(savedInstanceState: Bundle?) {
        val validation = ProjectRepository.validateProjectForLaunch(projectPath)
        if (!validation.isValid) {
            val msg = validation.errorMessage ?: "Invalid Godot project configuration."
            isLoadingFlow.value = false
            errorMessageFlow.value = msg
            addLog(LogLevel.ERROR, "Runner", msg)
            return
        }

        validation.configuredRenderer?.let { configured ->
            if (!configured.equals("gl_compatibility", ignoreCase = true)) {
                addLog(
                    LogLevel.WARNING,
                    "Renderer",
                    "Project requests '$configured', but preview forces '--rendering-method gl_compatibility'. Shaders or lighting may differ.",
                )
            }
        }
        validation.mainScenePath?.let { scene ->
            addLog(LogLevel.INFO, "Runner", "Verified main scene: $scene")
        }

        if (savedInstanceState != null && !runtimePackPath.isNullOrBlank() && File(runtimePackPath!!).exists()) {
            addLog(LogLevel.INFO, "Runner", "Reusing runtime PCK: $runtimePackPath")
            attachGodotFragment(savedInstanceState)
            return
        }

        scope.launch {
            addLog(LogLevel.INFO, "Runner", "Packing project directory into Godot 4.4.1 PCK v2…")
            val packResult = runCatching {
                val targetPck = GodotRuntimeManager.runtimePackFile(this@GodotPreviewActivity, projectName)
                GodotPckPacker.packProjectDirectory(
                    projectDir = File(projectPath),
                    outputPckFile = targetPck,
                )
            }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || isStopping.get()) return@withContext
                packResult.onSuccess { packed ->
                    runtimePackPath = packed.pckFile.absolutePath
                    addLog(
                        LogLevel.INFO,
                        "Runner",
                        "Packed runtime PCK: ${packed.pckFile.absolutePath} (files=${packed.fileCount}, bytes=${packed.totalBytes})",
                    )
                    attachGodotFragment(null)
                }.onFailure { err ->
                    val msg = "Failed to package project for Godot runtime: ${err.message ?: err.javaClass.simpleName}"
                    isLoadingFlow.value = false
                    errorMessageFlow.value = msg
                    addLog(LogLevel.ERROR, "Runner", msg)
                }
            }
        }
    }

    private fun attachGodotFragment(savedInstanceState: Bundle?) {
        val plannedArgs = runCatching {
            GodotRuntimeManager.buildCommandLine(projectPath, runtimePackPath)
        }.getOrElse { err ->
            val msg = err.message ?: "Unable to build Godot launch arguments."
            isLoadingFlow.value = false
            errorMessageFlow.value = msg
            addLog(LogLevel.ERROR, "Runner", msg)
            return
        }
        addLog(LogLevel.INFO, "Runner", "Planned Godot args: $plannedArgs")

        startInitTimeout()

        runCatching {
            if (savedInstanceState == null) {
                val fragment = GodotFragment()
                godotFragment = fragment
                supportFragmentManager.beginTransaction()
                    .replace(fragmentContainerId, fragment)
                    .commitNowAllowingStateLoss()
            } else {
                godotFragment = supportFragmentManager.findFragmentById(fragmentContainerId) as? GodotFragment
            }
        }.onFailure { err ->
            timeoutJob?.cancel()
            val msg = "Embedded Godot engine failed to start: ${err.message ?: err.javaClass.simpleName}"
            isLoadingFlow.value = false
            errorMessageFlow.value = msg
            addLog(LogLevel.ERROR, "Godot", msg)
        }
    }

    private fun startInitTimeout() {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(STARTUP_TIMEOUT_MS)
            if (isLoadingFlow.value && errorMessageFlow.value == null) {
                startupTimedOutFlow.value = true
                addLog(
                    LogLevel.WARNING,
                    "Runner",
                    "Godot main loop has not reported ready after ${STARTUP_TIMEOUT_MS / 1000}s. Open Console to inspect logs.",
                )
            }
        }
    }

    override fun getActivity(): Activity = this

    override fun getGodot(): Godot? = godotFragment?.godot

    override fun getCommandLine(): List<String> {
        val args = GodotRuntimeManager.buildCommandLine(projectPath, runtimePackPath)
        Log.i(TAG, "GodotHost.getCommandLine(): $args")
        addLog(LogLevel.INFO, "Runner", "GodotHost.getCommandLine(): $args")
        return args
    }

    override fun onGodotMainLoopStarted() {
        super.onGodotMainLoopStarted()
        timeoutJob?.cancel()
        startupTimedOutFlow.value = false
        isLoadingFlow.value = false
        addLog(LogLevel.INFO, "Godot", "Main loop started successfully.")
    }

    private fun startLogcatCapture() {
        logJob?.cancel()
        logJob = scope.launch {
            val pid = Process.myPid().toString()
            var proc: java.lang.Process? = null
            try {
                proc = Runtime.getRuntime().exec(arrayOf("logcat", "-v", "brief", "--pid=$pid"))
                logcatProcess = proc
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (isActive) {
                        val line = reader.readLine() ?: break
                        if (line.contains("godot", ignoreCase = true) ||
                            line.contains("SCRIPT ERROR", ignoreCase = true) ||
                            line.contains("ERROR:", ignoreCase = true) ||
                            line.contains("WARNING:", ignoreCase = true)
                        ) {
                            val level = when {
                                line.contains("E/") || line.contains("ERROR", ignoreCase = true) -> LogLevel.ERROR
                                line.contains("W/") || line.contains("WARNING", ignoreCase = true) -> LogLevel.WARNING
                                else -> LogLevel.STDOUT
                            }
                            val trimmed = line.trim().take(240)
                            addLog(level, "Godot", trimmed)
                            if (isLoadingFlow.value && errorMessageFlow.value == null && isFatalStartupError(trimmed)) {
                                timeoutJob?.cancel()
                                startupTimedOutFlow.value = false
                                isLoadingFlow.value = false
                                errorMessageFlow.value = trimmed
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // logcat may be unavailable in restricted/sandboxed environments; ignore safely
            } finally {
                runCatching { proc?.destroy() }
                if (logcatProcess === proc) logcatProcess = null
            }
        }
    }

    private fun isFatalStartupError(line: String): Boolean =
        line.contains("Couldn't load project data", ignoreCase = true) ||
            line.contains("Invalid project path specified", ignoreCase = true) ||
            line.contains("Unable to setup the Godot engine", ignoreCase = true) ||
            line.contains("Pack created with a newer version", ignoreCase = true) ||
            line.contains("Pack version unsupported", ignoreCase = true) ||
            line.contains("Engine initialization failed", ignoreCase = true)

    private fun addLog(level: LogLevel, tag: String, message: String) {
        if (level == LogLevel.ERROR) {
            Log.e(TAG, "[$tag] $message")
        } else {
            Log.i(TAG, "[$tag] $message")
        }
        val entry = ConsoleLogEntry(
            timestamp = GodotRuntimeManager.currentTimestamp(),
            level = level,
            tag = tag,
            message = message,
        )
        logsFlow.update { current -> (current + entry).takeLast(250) }
        GodotRuntimeManager.appendRunLogLine(this, level, tag, message)
    }

    private fun stopAndReturnToEditor() {
        if (!isStopping.compareAndSet(false, true)) return
        addLog(LogLevel.INFO, "Runner", "Stopping Godot preview and returning to editor.")
        restorePreviousOrientation()
        cleanupSubprocessAndJobs()
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        // Briefly defer isolated :godot process kill so finish() transition and log write complete cleanly.
        Handler(Looper.getMainLooper()).postDelayed({
            Process.killProcess(Process.myPid())
        }, STOP_KILL_DELAY_MS)
    }

    override fun onStop() {
        if (isFinishing || isStopping.get()) {
            restorePreviousOrientation()
        }
        super.onStop()
    }

    private fun cleanupSubprocessAndJobs() {
        timeoutJob?.cancel()
        logJob?.cancel()
        runCatching { logcatProcess?.destroy() }
        logcatProcess = null
        scope.cancel()
    }

    override fun onDestroy() {
        restorePreviousOrientation()
        cleanupSubprocessAndJobs()
        super.onDestroy()
    }
}

@Composable
private fun GodotPreviewOverlay(
    projectName: String,
    isLoading: Boolean,
    startupTimedOut: Boolean,
    errorMessage: String?,
    logs: List<ConsoleLogEntry>,
    onClearLogs: () -> Unit,
    onStop: () -> Unit,
    onBackToEditor: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    var consoleExpanded by remember { mutableStateOf(false) }
    val errorCount = remember(logs) { logs.count { it.level == LogLevel.ERROR } }

    Box(modifier = Modifier.fillMaxSize()) {
        // Loading overlay while engine initializes (blocks accidental taps into hidden viewport)
        AnimatedVisibility(
            visible = isLoading && errorMessage == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tokens.bgBase.copy(alpha = 0.92f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, if (startupTimedOut) tokens.accentWarning.copy(alpha = 0.7f) else tokens.borderSubtle),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(
                            color = if (startupTimedOut) tokens.accentWarning else tokens.accentSuccess,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = if (startupTimedOut) "Still starting $projectName…" else "Starting $projectName…",
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (startupTimedOut) {
                                "Startup is taking longer than expected. Check Console for Godot errors or unimported assets."
                            } else {
                                "Mounting embedded Godot 4 runtime"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                        )
                        if (startupTimedOut) {
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(
                                    text = "Console",
                                    icon = Icons.Rounded.Terminal,
                                    variant = PillButtonVariant.Secondary,
                                    onClick = { consoleExpanded = true },
                                )
                                PillButton(
                                    text = "Back",
                                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                    variant = PillButtonVariant.Primary,
                                    onClick = onBackToEditor,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Graceful error fallback card if Godot fails to load
        AnimatedVisibility(
            visible = errorMessage != null,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tokens.bgBase.copy(alpha = 0.96f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, tokens.accentError.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = tokens.accentError,
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Runtime failed to launch",
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.textPrimary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textSecondary,
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(
                                text = "Console",
                                icon = Icons.Rounded.Terminal,
                                variant = PillButtonVariant.Secondary,
                                onClick = { consoleExpanded = true },
                            )
                            PillButton(
                                text = "Back to Editor",
                                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                variant = PillButtonVariant.Primary,
                                onClick = onBackToEditor,
                            )
                        }
                    }
                }
            }
        }

        // Floating translucent pill control bar at top
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = tokens.surfaceElevated.copy(alpha = 0.84f),
                border = BorderStroke(1.dp, tokens.borderSubtle.copy(alpha = 0.9f)),
                shadowElevation = 8.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PillButton(
                        text = "Editor",
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        variant = PillButtonVariant.Secondary,
                        onClick = onBackToEditor,
                    )
                    PillButton(
                        text = "Stop",
                        icon = Icons.Rounded.Stop,
                        variant = PillButtonVariant.Primary,
                        onClick = onStop,
                    )
                    PillIconButton(
                        icon = Icons.Rounded.Terminal,
                        contentDescription = "Toggle runtime console",
                        highlighted = consoleExpanded,
                        showBadgeDot = errorCount > 0,
                        badgeColor = tokens.accentError,
                        onClick = { consoleExpanded = !consoleExpanded },
                    )
                }
            }
        }

        // Collapsible animated bottom console sheet
        AnimatedVisibility(
            visible = consoleExpanded,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars),
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
            ) + fadeIn(tween(180)),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(160)) + fadeOut(tween(150)),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .heightIn(min = 180.dp, max = 320.dp),
                shape = RoundedCornerShape(22.dp),
                color = tokens.surfaceElevated.copy(alpha = 0.95f),
                border = BorderStroke(1.dp, tokens.borderSubtle),
                shadowElevation = 12.dp,
            ) {
                val listState = rememberLazyListState()
                LaunchedEffect(logs.size) {
                    if (logs.isNotEmpty()) listState.animateScrollToItem(logs.lastIndex)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    if (errorCount > 0) tokens.accentError else tokens.accentSuccess,
                                    CircleShape,
                                ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Godot Console (${logs.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        PillIconButton(
                            icon = Icons.Rounded.DeleteSweep,
                            contentDescription = "Clear logs",
                            visualSize = 34.dp,
                            iconSize = 18.dp,
                            onClick = onClearLogs,
                        )
                        PillIconButton(
                            icon = Icons.Rounded.Close,
                            contentDescription = "Close console",
                            visualSize = 34.dp,
                            iconSize = 18.dp,
                            onClick = { consoleExpanded = false },
                        )
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(tokens.editorGutter)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (logs.isEmpty()) {
                            item {
                                Text(
                                    text = "Waiting for Godot stdout/stderr…",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = tokens.textSecondary,
                                )
                            }
                        } else {
                            items(logs, key = { it.id }) { entry ->
                                val tint = when (entry.level) {
                                    LogLevel.ERROR -> tokens.accentError
                                    LogLevel.WARNING -> tokens.accentWarning
                                    LogLevel.INFO -> tokens.accentInfo
                                    LogLevel.STDOUT -> tokens.textPrimary
                                }
                                Text(
                                    text = "[${entry.timestamp}] ${entry.message}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = tint,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
