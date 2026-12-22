package com.keymaper.app

import android.Manifest
import android.widget.ImageView
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.key
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun overlayOk(c: Context) = Settings.canDrawOverlays(c)

fun a11yOk(c: Context): Boolean {
    val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val cn = ComponentName(c, KeyMapperService::class.java)
    return s.split(':').any {
        it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true)
    }
}

fun notifOk(c: Context) = Build.VERSION.SDK_INT < 33 ||
    ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

data class AppItem(val pkg: String, val name: String, val icon: ImageBitmap, val isGame: Boolean)

@Suppress("DEPRECATION")
fun loadApps(c: Context): List<AppItem> {
    val pm = c.packageManager
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(i, 0)
        .filter { it.activityInfo.packageName != c.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { r ->
            val ai = r.activityInfo.applicationInfo
            val game = (Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) ||
                (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            AppItem(
                r.activityInfo.packageName,
                r.loadLabel(pm).toString(),
                r.loadIcon(pm).toBitmap(96, 96).asImageBitmap(),
                game
            )
        }
        .sortedWith(compareByDescending<AppItem> { it.isGame }.thenBy { it.name.lowercase() })
}

fun launchGame(c: Context, g: Game): Boolean {
    val li = c.packageManager.getLaunchIntentForPackage(g.pkg) ?: return false
    ContextCompat.startForegroundService(
        c, Intent(c, OverlayService::class.java).putExtra(OverlayService.EXTRA_PKG, g.pkg)
    )
    c.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}

@Composable
fun KeymaperApp() {
    var tab by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    AppBackground {
        Box(Modifier.fillMaxSize()) {
            Crossfade(tab, label = "tab") { t ->
                if (t == 0) HomeScreen(tick) { tab = 1 } else SettingsScreen(tick)
            }
            NavBar(tab, { tab = it }, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
fun NavBar(tab: Int, onTab: (Int) -> Unit, modifier: Modifier) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(bottom = 14.dp)
            .glass(RoundedCornerShape(16.dp))
            .background(Color(0xFF171D26))
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        NavItem("Home", Icons.Rounded.Home, tab == 0) { onTab(0) }
        NavItem("Pengaturan", Icons.Rounded.Settings, tab == 1) { onTab(1) }
    }
}

@Composable
fun NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, sel: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (sel) SolidColor(Purple) else SolidColor(Color.Transparent))
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, null, tint = if (sel) Color.White else Color(0xAAFFFFFF), modifier = Modifier.size(20.dp))
        Text(label, color = if (sel) Color.White else Color(0xAAFFFFFF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SolidColor(Purple))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun HomeScreen(tick: Int, goSettings: () -> Unit) {
    val ctx = LocalContext.current
    var games by remember { mutableStateOf(Store.games(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf<Game?>(null) }
    val ready = remember(tick) { overlayOk(ctx) && a11yOk(ctx) }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Row(Modifier.padding(top = 18.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(40.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Keymaper", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Mapping gamepad, keyboard, mouse", color = Color(0x99FFFFFF), fontSize = 11.sp)
                }
            }
            if (!ready) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .glass(RoundedCornerShape(12.dp))
                        .clickable { goSettings() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Izin belum lengkap", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Aktifkan overlay dan aksesibilitas di Pengaturan", color = Color(0x99FFFFFF), fontSize = 10.sp)
                    }
                    PillButton("Atur") { goSettings() }
                }
                Spacer(Modifier.height(16.dp))
            }
            Text("Game Saya", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            if (games.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .glass()
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Belum ada game", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("Tambahkan game dari HP kamu untuk mulai mapping tombol.", color = Color(0x99FFFFFF), fontSize = 11.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    PillButton("Tambah Game") { showAdd = true }
                }
            } else {
                LazyVerticalGrid(
                    GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 190.dp)
                ) {
                    items(games, key = { it.pkg }) { g ->
                        GameCard(g, onPlay = {
                            if (!ready) {
                                Toast.makeText(ctx, "Aktifkan izin dulu di Pengaturan", Toast.LENGTH_SHORT).show()
                                goSettings()
                            } else if (!launchGame(ctx, g)) {
                                Toast.makeText(ctx, "Game tidak ditemukan", Toast.LENGTH_SHORT).show()
                            }
                        }, onDelete = { del = g })
                    }
                }
            }
        }
        if (games.isNotEmpty()) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 100.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(SolidColor(Purple))
                    .clickable { showAdd = true }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Add, null, tint = Color.White)
                Text("Tambah Game", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
        }
    }

    if (showAdd) {
        AddGameDialog(games.map { it.pkg }.toSet(), { showAdd = false }) { a ->
            games = games + Game(a.pkg, a.name)
            Store.saveGames(ctx, games)
            showAdd = false
        }
    }
    del?.let { g ->
        Dialog(onDismissRequest = { del = null }) {
            Column(
                Modifier
                    .glass(RoundedCornerShape(16.dp))
                    .background(Color(0xFF171D26))
                    .padding(22.dp)
            ) {
                Text("Hapus ${g.name}?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text("Game dihapus dari daftar. Mapping tombol tetap tersimpan.", color = Color(0x99FFFFFF), fontSize = 11.sp)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x22FFFFFF))
                            .clickable { del = null }
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) { Text("Batal", color = Color.White, fontSize = 11.sp) }
                    PillButton("Hapus") {
                        games = games.filter { it.pkg != g.pkg }
                        Store.saveGames(ctx, games)
                        del = null
                    }
                }
            }
        }
    }
}

@Composable
fun GameCard(g: Game, onPlay: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val icon = remember(g.pkg) {
        runCatching { ctx.packageManager.getApplicationIcon(g.pkg).toBitmap(128, 128).asImageBitmap() }.getOrNull()
    }
    Box(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(14.dp))
            .clickable(onClick = onPlay)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (icon != null) {
                Image(icon, null, Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x22FFFFFF)))
            }
            Spacer(Modifier.height(10.dp))
            Text(g.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(SolidColor(Purple))
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text("Main", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        IconButton(onClick = onDelete, modifier = Modifier.align(Alignment.TopEnd).size(36.dp)) {
            Icon(Icons.Rounded.Close, null, tint = Color(0x88FFFFFF), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun AddGameDialog(existing: Set<String>, onDismiss: () -> Unit, onAdd: (AppItem) -> Unit) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    val apps by produceState(emptyList<AppItem>()) {
        value = withContext(Dispatchers.Default) { loadApps(ctx) }
    }
    val shown = apps.filter { it.name.contains(q, true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.8f)
                .glass(RoundedCornerShape(16.dp))
                .background(Color(0xFF171D26))
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tambah Game", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, null, tint = Color.White) }
            }
            TextField(
                value = q,
                onValueChange = { q = it },
                placeholder = { Text("Cari aplikasi", color = Color(0x77FFFFFF)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color(0x22FFFFFF),
                    unfocusedContainerColor = Color(0x22FFFFFF),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Purple
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            if (apps.isEmpty()) {
                Text("Memuat aplikasi…", color = Color(0x99FFFFFF), modifier = Modifier.padding(12.dp))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown, key = { it.pkg }) { a ->
                    val added = a.pkg in existing
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !added) { onAdd(a) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(a.icon, null, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.pkg, color = Color(0x77FFFFFF), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (added) Text("Ditambahkan", color = Color(0x77FFFFFF), fontSize = 10.sp)
                        else if (a.isGame) Text("Game", color = PurpleSoft, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingCard(title: String, desc: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .glass()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (ok) Purple else Color(0xFF8A8A8A))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(desc, color = Color(0x99FFFFFF), fontSize = 10.sp)
        }
        if (!ok) PillButton(action, onClick = onClick)
        else Text("Aktif", color = Purple, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SettingsScreen(tick: Int) {
    val ctx = LocalContext.current
    val o = remember(tick) { overlayOk(ctx) }
    val a = remember(tick) { a11yOk(ctx) }
    var n by remember(tick) { mutableStateOf(notifOk(ctx)) }
    var opacity by remember { mutableFloatStateOf(Store.opacity(ctx)) }
    var size by remember { mutableFloatStateOf(Store.size(ctx)) }
    var rev by remember { mutableIntStateOf(0) }
    var mouseOn by remember { mutableStateOf(Store.mouseArrow(ctx)) }
    var focusOn by remember { mutableStateOf(Store.focusInput(ctx)) }
    var csize by remember { mutableFloatStateOf(Store.cursorSize(ctx)) }
    var cspeed by remember { mutableFloatStateOf(Store.cursorSpeed(ctx)) }
    var lookSpeed by remember { mutableFloatStateOf(Store.lookSpeed(ctx)) }
    val pickers = (0..1).map { kind ->
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
            if (u != null) {
                if (importCursor(ctx, u, kind)) {
                    rev++
                    Bus.refresh?.invoke()
                } else Toast.makeText(ctx, "Gagal membaca gambar", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { n = it }
    var presetRevision by remember { mutableIntStateOf(0) }
    var pendingPresetExport by remember { mutableStateOf("") }
    val presetExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(pendingPresetExport.toByteArray(Charsets.UTF_8)) }
                ?: error("Tidak bisa menulis file")
        }.onSuccess { Toast.makeText(ctx, "Preset berhasil diekspor", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(ctx, "Ekspor gagal: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    val presetImporter = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val json = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("File tidak bisa dibaca")
            Store.importPreset(ctx, json)
        }.onSuccess { name ->
            presetRevision++
            Toast.makeText(ctx, "Preset $name berhasil diimpor", Toast.LENGTH_LONG).show()
        }.onFailure { Toast.makeText(ctx, "Impor gagal: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    val sliderColors = SliderDefaults.colors(
        thumbColor = Color.White,
        activeTrackColor = Purple,
        inactiveTrackColor = Color(0x33FFFFFF)
    )
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Pengaturan", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Preset Mapping", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("Simpan, ekspor, dan pulihkan preset tanpa menghapus preset lama.", color = Color(0x99FFFFFF), fontSize = 10.sp)
                }
                PillButton("＋ Impor") { presetImporter.launch("application/json") }
            }
            val savedPresets = remember(presetRevision) { Store.presets(ctx) }
            if (savedPresets.isEmpty()) {
                Text("Belum ada preset tersimpan. Buat preset dari menu Preset di overlay saat bermain.", color = Color(0x88FFFFFF), fontSize = 10.sp)
            } else {
                savedPresets.forEach { preset ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x221FFFFFF)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("${preset.mappings.size} mapping", color = Color(0x99FFFFFF), fontSize = 10.sp)
                        }
                        PillButton("Ekspor") {
                            pendingPresetExport = Store.exportPreset(preset)
                            presetExporter.launch("${preset.name}.keymaper.json")
                        }
                    }
                }
            }
        }
        SettingCard("Tampil di atas aplikasi lain", "Wajib untuk overlay tombol mapping", o, "Buka") {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        }
        SettingCard("Layanan aksesibilitas", "Wajib untuk membaca keyboard, gamepad, mouse dan mengetuk layar", a, "Buka") {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            SettingCard("Notifikasi", "Untuk kontrol tampilkan, sembunyikan, tutup overlay", n, "Izinkan") {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        Column(Modifier.fillMaxWidth().glass().padding(18.dp)) {
            Text("Tampilan Overlay", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Text("Transparansi tombol", color = Color(0x99FFFFFF), fontSize = 10.sp)
            Slider(opacity, { opacity = it }, valueRange = 0.2f..1f, colors = sliderColors, onValueChangeFinished = { Store.setOpacity(ctx, opacity); Bus.refresh?.invoke() })
            Text("Ukuran tombol", color = Color(0x99FFFFFF), fontSize = 10.sp)
            Slider(size, { size = it }, valueRange = 16f..44f, colors = sliderColors, onValueChangeFinished = { Store.setSize(ctx, size); Bus.refresh?.invoke() })
        }
        Row(Modifier.fillMaxWidth().glass().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Input analog dan D-pad", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Wajib agar analog dan D-pad terbaca di Android 7 sampai 13. Jika game berhenti saat dibuka, matikan. Berlaku saat game dibuka lagi.", color = Color(0x99FFFFFF), fontSize = 10.sp)
            }
            Switch(
                focusOn, { focusOn = it; Store.setFocusInput(ctx, it) },
                colors = SwitchDefaults.colors(checkedTrackColor = Purple, checkedThumbColor = Color.White)
            )
        }
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Panah Kursor", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tampilkan panah mouse", color = Color.White, fontSize = 12.sp)
                    Text("Panah custom mengikuti mouse fisik", color = Color(0x99FFFFFF), fontSize = 10.sp)
                }
                Switch(
                    mouseOn, { mouseOn = it; Store.setMouseArrow(ctx, it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Purple, checkedThumbColor = Color.White)
                )
            }
            CursorRow("Panah mouse", 0, rev, { pickers[0].launch("image/*") }) {
                Store.cursorPath(ctx, 0)?.let { File(it).delete() }
                Store.setCursorPath(ctx, 0, null)
                rev++
                Bus.refresh?.invoke()
            }
            CursorRow("Panah gamepad", 1, rev, { pickers[1].launch("image/*") }) {
                Store.cursorPath(ctx, 1)?.let { File(it).delete() }
                Store.setCursorPath(ctx, 1, null)
                rev++
                Bus.refresh?.invoke()
            }
            Text("Ukuran panah", color = Color(0x99FFFFFF), fontSize = 10.sp)
            Slider(csize, { csize = it }, valueRange = 20f..96f, colors = sliderColors, onValueChangeFinished = { Store.setCursorSize(ctx, csize); Bus.refresh?.invoke() })
            Text("Kecepatan panah gamepad", color = Color(0x99FFFFFF), fontSize = 10.sp)
            Slider(cspeed, { cspeed = it }, valueRange = 2f..20f, colors = sliderColors, onValueChangeFinished = { Store.setCursorSpeed(ctx, cspeed) })
        }
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Kamera", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text("Kecepatan analog kanan / Look", color = Color(0x99FFFFFF), fontSize = 10.sp)
            Slider(lookSpeed, { lookSpeed = it }, valueRange = 0.5f..3f, colors = sliderColors, onValueChangeFinished = { Store.setLookSpeed(ctx, lookSpeed) })
        }
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Cara Pakai", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            listOf(
                "1. Aktifkan izin overlay dan aksesibilitas.",
                "2. Tambah game di Home lalu tekan Main.",
                "3. Ketuk gelembung ikon di game, pilih Edit.",
                "4. Pilih +Tombol, ketuk posisi di layar, lalu tekan tombol keyboard, gamepad atau klik mouse.",
                "   Setelah itu pilih fungsi tombol (Serang, Lompat, dst). Seret tombol untuk memindah, ketuk tombol untuk Nama atau Hapus.",
                "   Tombol, Analog, Info menampilkan atau menyembunyikan tombol, lingkaran analog, dan daftar keterangan (muncul 8 detik setelah Main). Uji menampilkan nilai analog dan D-pad langsung.",
                "5. +Stick untuk analog kiri, WASD, D-pad. +Look untuk analog kanan dan gerak mouse.",
                "6. Panah gamepad: tekan D-pad Atas dan Bawah bersamaan (atau Atas lalu Bawah cepat) untuk menampilkan atau menyembunyikan. Geser dengan analog kiri atau D-pad. Klik: tombol A atau +Klik. +Panah adalah tombol pengganti kombo.",
                "7. Tekan Main untuk mulai. Sembunyi menyembunyikan overlay, mapping tetap jalan. Tutup menghentikan semuanya."
            ).forEach { Text(it, color = Color(0xAAFFFFFF), fontSize = 10.sp, lineHeight = 14.sp) }
        }
        Text("Keymaper v1.0", color = Color(0x55FFFFFF), fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
fun CursorRow(title: String, kind: Int, rev: Int, onPick: () -> Unit, onReset: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x22FFFFFF))
                .padding(8.dp)
        ) {
            key(rev) {
                AndroidView(
                    factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_START } },
                    update = { applyCursor(it, kind) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 12.sp)
            Text("Gambar atau GIF", color = Color(0x99FFFFFF), fontSize = 10.sp)
        }
        PillButton("Pilih", onClick = onPick)
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x22FFFFFF))
                .clickable(onClick = onReset)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) { Text("Reset", color = Color.White, fontSize = 11.sp) }
    }
}
