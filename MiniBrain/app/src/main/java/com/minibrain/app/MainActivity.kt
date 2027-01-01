package com.minibrain.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.minibrain.app.ai.BrainEngine
import com.minibrain.app.ai.LiteRtLocalBrain
import com.minibrain.app.ai.LocalModelManager
import com.minibrain.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Night = Color(0xFF07111F)
private val Panel = Color(0xFF101F32)
private val Cyan = Color(0xFF59D9F5)
private val Mint = Color(0xFF7EF0CF)
private val Muted = Color(0xFF91A7BC)

class MainActivity : ComponentActivity() {
    private lateinit var dao: BrainDao
    private val engine = BrainEngine()
    private val prefs by lazy {
        val key = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(this, "brain_secure_settings", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dao = BrainDatabase.get(this).dao()
        setContent { MiniBrainApp(dao, engine, prefs.getString("url", "") ?: "",
            prefs.getString("model", "") ?: "", prefs.getString("key", "") ?: "", ::saveSettings) }
    }
    private fun saveSettings(url: String, model: String, key: String) {
        prefs.edit().putString("url", url).putString("model", model).putString("key", key).apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MiniBrainApp(dao: BrainDao, engine: BrainEngine, initialUrl: String, initialModel: String,
                         initialKey: String, saveSettings: (String, String, String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val localBrain = remember { LiteRtLocalBrain() }
    DisposableEffect(Unit) { onDispose { localBrain.close() } }
    val messages by dao.observeMessages().collectAsState(initial = emptyList())
    val memories by dao.observeMemories().collectAsState(initial = emptyList())
    var tab by remember { mutableIntStateOf(0) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("آماده دریافت فرمان") }
    var url by remember { mutableStateOf(initialUrl) }
    var model by remember { mutableStateOf(initialModel) }
    var apiKey by remember { mutableStateOf(initialKey) }
    var newMemory by remember { mutableStateOf("") }
    var localModelInstalled by remember { mutableStateOf(LocalModelManager.isDownloaded(context)) }
    var localModelReady by remember { mutableStateOf(false) }
    var localModelBusy by remember { mutableStateOf(false) }
    var localModelProgress by remember { mutableIntStateOf(0) }
    var localModelStatus by remember { mutableStateOf(if (localModelInstalled) "مدل روی گوشی موجود است" else "مدل آفلاین هنوز دریافت نشده") }
    val scope = rememberCoroutineScope()
    val latestReply = messages.lastOrNull { it.role == "assistant" }?.content
    MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, secondary = Mint, background = Night, surface = Panel)) {
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = Night, titleContentColor = Color.White),
                title = { Column {
                    Text("MINI BRAIN", fontWeight = FontWeight.Black, letterSpacing = 2.sp, fontSize = 18.sp)
                    Text("PERSONAL INTELLIGENCE CORE", color = Muted, fontSize = 9.sp, letterSpacing = 1.4.sp)
                } }, actions = { IconButton(onClick = { tab = 2 }) { Icon(Icons.Default.Tune, "تنظیمات", tint = Cyan) } })
        }, bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B1929)) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.AutoAwesome, null) }, label = { Text("مرکز") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Memory, null) }, label = { Text("حافظه") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("تنظیمات") })
            }
        }) { padding ->
            when (tab) {
                0 -> HomeScreen(padding, status, busy, input, { input = it }, latestReply, memories.size, localModelReady) {
                    val question = input.trim()
                    if (question.isNotBlank() && !busy) {
                        input = ""; busy = true; status = "در حال پردازش درخواست"
                        scope.launch {
                            dao.addMessage(ChatMessage(role = "user", content = question))
                            val saved = dao.recentMemories().map { it.content }
                            val answer = try {
                                when {
                                    localModelReady -> {
                                        status = "پردازش با هوش مصنوعی روی گوشی"
                                        localBrain.reply("حافظه کاربر:\n" + saved.joinToString("\n") + "\n\nدرخواست: " + question)
                                    }
                                    url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() -> withContext(Dispatchers.IO) {
                                        engine.onlineReply(url, apiKey, model, question, saved)
                                    }
                                    else -> engine.localReply(question, saved)
                                }
                            } catch (e: Exception) { "موتور هوش مصنوعی فعلاً پاسخ‌گو نیست. " + (e.message ?: "خطای نامشخص") }
                            dao.addMessage(ChatMessage(role = "assistant", content = answer))
                            status = if (localModelReady) "هوش مصنوعی محلی فعال" else if (url.isNotBlank() && apiKey.isNotBlank()) "پاسخ از موتور آنلاین" else "حالت پایه؛ مدل هوشمند هنوز فعال نیست"
                            busy = false
                        }
                    }
                }
                1 -> Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("حافظه بلندمدت", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("اطلاعات ذخیره‌شده در گفت‌وگوهای بعدی قابل استفاده‌اند.", color = Muted)
                    OutlinedTextField(value = newMemory, onValueChange = { newMemory = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("چه چیزی را به خاطر بسپارم؟") }, minLines = 2, colors = brainFieldColors())
                    Button(onClick = { if (newMemory.isNotBlank()) scope.launch { dao.addMemory(Memory(content = newMemory.trim())); newMemory = "" } },
                        enabled = newMemory.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("ذخیره در حافظه") }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(memories, key = { it.id }) { memory ->
                            Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.BubbleChart, null, tint = Mint); Spacer(Modifier.width(10.dp))
                                    Text(memory.content, Modifier.weight(1f), color = Color.White)
                                    IconButton(onClick = { scope.launch { dao.deleteMemory(memory.id) } }) { Icon(Icons.Default.DeleteOutline, "حذف", tint = Muted) }
                                }
                            }
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("هسته هوشمند", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text(localModelStatus, color = Muted)
                    if (localModelBusy) {
                        LinearProgressIndicator(progress = { localModelProgress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text("دریافت مدل: $localModelProgress٪", color = Cyan)
                    }
                    Button(enabled = !localModelBusy, onClick = {
                        localModelBusy = true
                        scope.launch {
                            try {
                                val file = if (localModelInstalled) LocalModelManager.modelFile(context)
                                    else LocalModelManager.download(context) { localModelProgress = it }
                                localModelInstalled = true; localBrain.load(file.absolutePath); localModelReady = true
                                localModelStatus = "مدل آفلاین فعال است"; status = "هوش مصنوعی محلی فعال"
                            } catch (e: Exception) { localModelStatus = "فعال‌سازی ناموفق: " + (e.message ?: "خطای نامشخص") }
                            finally { localModelBusy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Downloading, null); Spacer(Modifier.width(8.dp))
                        Text(if (localModelInstalled) "فعال‌سازی مدل آفلاین" else "دریافت مدل آفلاین (حدود ۳۲۹ مگابایت)")
                    }
                    HorizontalDivider(color = Color(0xFF294057))
                    Text("اتصال به هوش مصنوعی آنلاین", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("آدرس پایه API") }, singleLine = true, colors = brainFieldColors())
                    OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text("نام مدل") }, singleLine = true, colors = brainFieldColors())
                    OutlinedTextField(apiKey, { apiKey = it }, modifier = Modifier.fillMaxWidth(), label = { Text("کلید API") }, singleLine = true, colors = brainFieldColors())
                    Button(onClick = { saveSettings(url.trim(), model.trim(), apiKey.trim()); status = "تنظیمات ذخیره شد" }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Save, null); Spacer(Modifier.width(8.dp)); Text("ذخیره اتصال")
                    }
                    OutlinedButton(onClick = { scope.launch { dao.clearMessages(); status = "تاریخچه پاک شد" } }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.DeleteSweep, null); Spacer(Modifier.width(8.dp)); Text("پاک کردن تاریخچه")
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    padding: PaddingValues, status: String, busy: Boolean, input: String, onInput: (String) -> Unit,
    latestReply: String?, memoryCount: Int, localReady: Boolean, onSend: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("YOUR AI COMPANION", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Text("سلام، من کنارتم.", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            Surface(color = Color(0xFF102C35), shape = RoundedCornerShape(30.dp)) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if (localReady) Mint else Cyan, CircleShape))
                    Spacer(Modifier.width(6.dp)); Text(if (localReady) "LOCAL CORE" else "STANDBY", color = Mint, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BrainAvatar(busy)
                Spacer(Modifier.height(8.dp))
                Text(if (busy) "دارم فکر می‌کنم..." else "MINI", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp)
                Text("هوش همراه تو", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                Surface(color = Panel, shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF23445A))) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (busy) Icons.Default.AutoMode else Icons.Default.Sensors, null, tint = Cyan, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp)); Text(status, color = Color(0xFFB8C9D9), fontSize = 11.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            InfoTile("حافظه", "$memoryCount مورد", Icons.Default.Memory, Modifier.weight(1f))
            InfoTile("وضعیت", if (localReady) "فعال" else "آماده‌به‌کار", Icons.Default.Bolt, Modifier.weight(1f))
        }
        if (!latestReply.isNullOrBlank()) {
            Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Text(latestReply, color = Color(0xFFD5E4F0), fontSize = 12.sp, modifier = Modifier.padding(12.dp), maxLines = 3)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel)
            .border(1.dp, Color(0xFF28465D), RoundedCornerShape(20.dp)).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = input, onValueChange = onInput, modifier = Modifier.weight(1f),
                placeholder = { Text("با Mini صحبت کن...", color = Muted) }, maxLines = 3, colors = brainFieldColors(), shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onSend, enabled = input.isNotBlank() && !busy,
                modifier = Modifier.size(48.dp).background(Cyan, CircleShape)) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Night, strokeWidth = 2.dp)
                else Icon(Icons.Default.ArrowUpward, "ارسال", tint = Night)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun BrainAvatar(active: Boolean) {
    val glow = if (active) Mint else Cyan
    Box(Modifier.size(252.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.18f), Color.Transparent), c, size.minDimension * 0.49f), size.minDimension * 0.49f, c)
            drawCircle(glow.copy(alpha = 0.22f), size.minDimension * 0.43f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            drawCircle(glow.copy(alpha = 0.55f), size.minDimension * 0.36f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            drawArc(glow, 205f, 105f, false, Offset(size.width * 0.08f, size.height * 0.08f), Size(size.width * 0.84f, size.height * 0.84f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            drawArc(Mint.copy(alpha = 0.8f), 25f, 75f, false, Offset(size.width * 0.08f, size.height * 0.08f), Size(size.width * 0.84f, size.height * 0.84f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            listOf(20f, 145f, 265f).forEach { angle ->
                val rad = Math.toRadians(angle.toDouble())
                drawCircle(glow, 3.dp.toPx(), Offset(c.x + kotlin.math.cos(rad).toFloat() * size.minDimension * 0.43f,
                    c.y + kotlin.math.sin(rad).toFloat() * size.minDimension * 0.43f))
            }
        }
        Box(Modifier.size(154.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFF244D69), Color(0xFF10243B), Color(0xFF091522))))
            .border(2.dp, glow.copy(alpha = 0.8f), CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                drawCircle(Color(0xFF183B55), w * 0.39f, Offset(w * 0.5f, h * 0.52f))
                drawCircle(Color(0xFF2D6A83), w * 0.31f, Offset(w * 0.5f, h * 0.48f))
                drawRoundRect(Color(0xFFB7F4ED), Offset(w * 0.27f, h * 0.39f), Size(w * 0.15f, h * 0.11f), androidx.compose.ui.geometry.CornerRadius(w * 0.06f))
                drawRoundRect(Color(0xFFB7F4ED), Offset(w * 0.58f, h * 0.39f), Size(w * 0.15f, h * 0.11f), androidx.compose.ui.geometry.CornerRadius(w * 0.06f))
                drawArc(Color(0xFFB7F4ED), 15f, 150f, false, Offset(w * 0.36f, h * 0.48f), Size(w * 0.28f, h * 0.20f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.025f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                drawCircle(glow.copy(alpha = 0.7f), w * 0.025f, Offset(w * 0.5f, h * 0.19f))
            }
        }
    }
}

@Composable
private fun InfoTile(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = modifier) {
        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Cyan, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Column { Text(title, color = Muted, fontSize = 10.sp); Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun brainFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
    focusedBorderColor = Cyan, unfocusedBorderColor = Color(0xFF35516A),
    focusedLabelColor = Cyan, unfocusedLabelColor = Muted, cursorColor = Cyan,
    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent
)
