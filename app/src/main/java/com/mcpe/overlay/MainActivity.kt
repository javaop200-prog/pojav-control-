package com.mcpe.overlay

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val resumes = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Dashboard(resumes.intValue) } }
    }

    override fun onResume() { super.onResume(); resumes.intValue++ }
}

private fun a11yOn(c: Context): Boolean {
    val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    val cn = ComponentName(c, InjectorService::class.java)
    return s.contains(cn.flattenToString()) || s.contains(cn.flattenToShortString())
}

@Composable
private fun StatusRow(title: String, status: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(status, style = MaterialTheme.typography.bodySmall,
                color = if (ok) Color(0xFF66BB6A) else MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun Tune(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Text("$label: ${"%.2f".format(v)}")
    Slider(value = v, onValueChange = { v = it }, valueRange = range, onValueChangeFinished = { onDone(v) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard(resume: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var local by remember { mutableIntStateOf(0) }
    val key = resume + local
    val st: AppState? by remember { Store.flow(ctx) }.collectAsState(initial = null)
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    fun commit(block: AppState.() -> Unit) { val s = st ?: return; scope.launch { Store.save(ctx, s.mutate(block)) } }

    DisposableEffect(Unit) {
        val l = Shizuku.OnBinderReceivedListener { local++ }
        val r = Shizuku.OnRequestPermissionResultListener { _, _ -> local++ }
        runCatching { Shizuku.addBinderReceivedListenerSticky(l); Shizuku.addRequestPermissionResultListener(r) }
        onDispose { runCatching { Shizuku.removeBinderReceivedListener(l); Shizuku.removeRequestPermissionResultListener(r) } }
    }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) }

    var exportIdx by remember { mutableIntStateOf(-1) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = st?.profiles?.getOrNull(exportIdx)
        if (uri != null && p != null) ctx.contentResolver.openOutputStream(uri)?.use { it.write(p.toJson().toByteArray()) }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            val p = parseProfile(text)
            commit { profiles.add(p); active = profiles.lastIndex }
        }.onFailure { toast("Not a valid layout file") }
    }

    val overlayOk = remember(key) { Settings.canDrawOverlays(ctx) }
    val shizuku = remember(key) {
        when {
            !runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> 0
            ShizukuBackend.ready() -> 2
            else -> 1
        }
    }
    val a11y = remember(key) { a11yOn(ctx) }
    var newName by remember { mutableStateOf("") }

    fun startOverlay(edit: Boolean) {
        if (!Settings.canDrawOverlays(ctx)) { toast("Grant 'Display over other apps' first"); return }
        ctx.startForegroundService(Intent(ctx, OverlayService::class.java).putExtra("edit", edit))
    }

    Scaffold(topBar = { TopAppBar(title = { Text("MCPE Control Overlay") }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card { Column(Modifier.padding(12.dp)) {
                Text("Setup", style = MaterialTheme.typography.titleMedium)
                StatusRow("Display over other apps", if (overlayOk) "Granted" else "Required", overlayOk, "Open") {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                }
                StatusRow("Shizuku (key + mouse injection)",
                    when (shizuku) { 0 -> "Not running - start it from the Shizuku app"; 1 -> "Running - permission needed"; else -> "Ready" },
                    shizuku == 2, "Grant") {
                    if (shizuku == 0) toast("Start Shizuku first") else runCatching { Shizuku.requestPermission(1001) }
                }
                StatusRow("Accessibility fallback (taps/swipes only, no keys)",
                    if (a11y) "Enabled" else "Optional", a11y, "Open") {
                    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            } }

            val s = st
            if (s != null) {
                Card { Column(Modifier.padding(12.dp)) {
                    Text("Profiles", style = MaterialTheme.typography.titleMedium)
                    s.profiles.forEachIndexed { i, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = i == s.active, onClick = { commit { active = i } })
                            Text("${p.name} (${p.buttons.size})", Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                scope.launch { Store.save(ctx, s.mutate { active = i }); startOverlay(true) }
                            }) { Text("Edit") }
                            TextButton(onClick = {
                                commit { profiles.add(parseProfile(profiles[i].toJson()).apply { name = "$name copy" }) }
                            }) { Text("Copy") }
                            TextButton(onClick = { exportIdx = i; exporter.launch("${p.name}.json") }) { Text("Export") }
                            TextButton(onClick = {
                                if (s.profiles.size > 1) commit { profiles.removeAt(i); active = active.coerceIn(0, profiles.lastIndex) }
                                else toast("Keep at least one profile")
                            }) { Text("Delete") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(newName, { newName = it }, Modifier.weight(1f), label = { Text("New profile name") }, singleLine = true)
                        TextButton(onClick = {
                            val n = newName.ifBlank { "Profile ${s.profiles.size + 1}" }
                            commit { profiles.add(Defaults.layout(n)); active = profiles.lastIndex }; newName = ""
                        }) { Text("Create") }
                    }
                    TextButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import JSON") }
                } }

                Card { Column(Modifier.padding(12.dp)) {
                    Text("Sensitivity", style = MaterialTheme.typography.titleMedium)
                    val t = s.tuning
                    Tune("Camera sensitivity (x)", t.lookSens, 0.1f..5f) { v -> commit { tuning.lookSens = v } }
                    Tune("X multiplier", t.xMul, 0.1f..3f) { v -> commit { tuning.xMul = v } }
                    Tune("Y multiplier", t.yMul, 0.1f..3f) { v -> commit { tuning.yMul = v } }
                    Tune("Cursor speed", t.cursorSpeed, 0.2f..6f) { v -> commit { tuning.cursorSpeed = v } }
                    Tune("Cursor size (dp)", t.cursorSizeDp, 12f..64f) { v -> commit { tuning.cursorSizeDp = v } }
                    Tune("Swipe threshold (dp)", t.swipeThresholdDp, 0f..40f) { v -> commit { tuning.swipeThresholdDp = v } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Grid snap in editor", Modifier.weight(1f))
                        Switch(t.snap, { v -> commit { tuning.snap = v } })
                    }
                } }
            }

            Button(Modifier.fillMaxWidth(), onClick = {
                startOverlay(false)
                if (Settings.canDrawOverlays(ctx)) {
                    ctx.packageManager.getLaunchIntentForPackage("com.mojang.minecraftpe")?.let { ctx.startActivity(it) }
                        ?: toast("Minecraft (com.mojang.minecraftpe) not found")
                }
            }) { Text("Launch Overlay & Open Minecraft") }
            TextButton(onClick = { ctx.stopService(Intent(ctx, OverlayService::class.java)) }) { Text("Stop overlay") }
        }
    }
}
