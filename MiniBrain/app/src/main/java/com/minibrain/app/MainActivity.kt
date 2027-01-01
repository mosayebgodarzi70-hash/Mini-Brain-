package com.minibrain.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    var status by remember { mutableStateOf("برای پاسخ هوشمند، اتصال آنلاین را یک‌بار تنظیم کن") }
    var url by remember { mutableStateOf(initialUrl.ifBlank { "https://generativelanguage.googleapis.com" }) }
    var model by remember { mutableStateOf(initialModel.ifBlank { "gemini-3.8-flash" }) }
    var apiKey by remember { mutableStateOf(initialKey) }
    var testingConnection by remember { mutableStateOf(false) }
    var newMemory by remember { mutableStateOf("") }
    var localModelInstalled by remember { mutableStateOf(LocalModelManager.isDownloaded(context)) }
    var localModelReady by remember { mutableStateOf(false) }
    var localModelBusy by remember { mutableStateOf(false) }
    var localModelProgress by remember { mutableIntStateOf(0) }
    var localModelStatus by remember { mutableStateOf(if (localModelInstalled) "مدل روی گوشی موجود است" else "مدل آفلاین هنوز دریافت نشده") }
    val scope = rememberCoroutineScope()
    val latestReply = messages.lastOrNull { it.role == "assistant" }?.content
    val onlineReady = url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
    MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, secondary = Mint, background = Night, surface = Panel)) {
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = Night, titleContentColor = Color.White),
                title = { Column {
                    Text("xinny", fontWeight = FontWeight.Black, letterSpacing = 2.sp, fontSize = 20.sp)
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
                0 -> HomeScreen(padding, status, busy, input, { input = it }, latestReply, messages.takeLast(12), memories.size, onlineReady, localModelReady) {
                    val question = input.trim()
                    if (question.isNotBlank() && !busy) {
                        input = ""; busy = true; status = "در حال پردازش درخواست"
                        scope.launch {
                            dao.addMessage(ChatMessage(role = "user", content = question))
                            val saved = dao.recentMemories().map { it.content }
                            val answer = try {
                                when {
                                    url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() -> withContext(Dispatchers.IO) {
                                        engine.onlineReply(url, apiKey, model, question, saved, messages.takeLast(10).map { it.role to it.content })
                                    }
                                    localModelReady -> {
                                        status = "پردازش با مدل آفلاین اختیاری"
                                        localBrain.reply("حافظه کاربر:\n" + saved.joinToString("\n") + "\n\nدرخواست: " + question)
                                    }
                                    else -> "برای اینکه همین‌جا پاسخ واقعی هوش مصنوعی دریافت کنی، فقط یک‌بار اتصال امن API را در تنظیمات کامل کن. مدل محلی لازم نیست نصب شود؛ پس از اتصال، پاسخ‌ها آنلاین دریافت می‌شوند."
                                }
                            } catch (e: Exception) { "موتور هوش مصنوعی فعلاً پاسخ‌گو نیست. " + (e.message ?: "خطای نامشخص") }
                            dao.addMessage(ChatMessage(role = "assistant", content = answer))
                            status = if (localModelReady) "هوش مصنوعی محلی فعال" else if (onlineReady) "پاسخ از موتور آنلاین" else "اتصال آنلاین هنوز تنظیم نشده است"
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
                    Text("هوش مصنوعی رایگان", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("اتصال Gemini با سهمیه رایگان؛ بدون اشتراک و بدون نصب مدل روی گوشی.", color = Mint, fontSize = 12.sp)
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
                        Text(if (localModelInstalled) "فعال‌سازی مدل آفلاین (اختیاری)" else "دریافت مدل آفلاین (اختیاری، حدود ۳۲۹ مگابایت)")
                    }
                    HorizontalDivider(color = Color(0xFF294057))
                    Text("اتصال رایگان Gemini", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("سرور رایگان Gemini") }, singleLine = true, colors = brainFieldColors())
                    OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text("مدل رایگان Gemini") }, singleLine = true, colors = brainFieldColors())
                    OutlinedTextField(apiKey, { apiKey = it }, modifier = Modifier.fillMaxWidth(), label = { Text("کلید رایگان Gemini (رمزگذاری‌شده ذخیره می‌شود)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = brainFieldColors())
                    Button(onClick = { saveSettings(url.trim(), model.trim(), apiKey.trim()); status = "تنظیمات ذخیره شد" }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Save, null); Spacer(Modifier.width(8.dp)); Text("ذخیره اتصال")
                    }
                    OutlinedButton(
                        enabled = !testingConnection && apiKey.isNotBlank() && url.startsWith("https://") && model.isNotBlank(),
                        onClick = {
                            testingConnection = true
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        engine.onlineReply(url.trim(), apiKey.trim(), model.trim(), "فقط عبارت «اتصال برقرار است» را بنویس.", emptyList())
                                    }
                                    "اتصال هوش مصنوعی موفق بود"
                                } catch (e: Exception) {
                                    "آزمایش اتصال ناموفق: " + (e.message ?: "خطای نامشخص")
                                }
                                testingConnection = false
                            }
                        }, modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Wifi, null); Spacer(Modifier.width(8.dp))
                        Text(if (testingConnection) "در حال آزمایش اتصال..." else "آزمایش اتصال هوش مصنوعی")
                    }
                    Text("برای ساخت کلید رایگان Google AI Studio وارد aistudio.google.com شوید. کلید روی گوشی رمزگذاری می‌شود. اشتراک یا پرداخت لازم نیست؛ سهمیه رایگان محدود است و با تمام شدن آن پاسخ‌گویی متوقف می‌شود.", color = Muted, fontSize = 11.sp)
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
    latestReply: String?, conversation: List<ChatMessage>, memoryCount: Int, onlineReady: Boolean, localReady: Boolean, onSend: () -> Unit
) {
    val scroll = androidx.compose.foundation.rememberScrollState()
    Column(
        Modifier.fillMaxSize().padding(padding)
            .background(Brush.verticalGradient(listOf(Color(0xFF07111F), Color(0xFF0A1929), Color(0xFF07111F))))
            .verticalScroll(scroll).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("مرکز فرماندهی", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                Text("MINI BRAIN  /  AUTONOMOUS CORE", color = Muted, fontSize = 9.sp, letterSpacing = 1.3.sp)
            }
            Surface(color = Color(0xFF102B32), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Color(0xFF276052))) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if (busy) Cyan else Mint, CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Text(if (busy) "در حال اجرا" else if (onlineReady) "هوش آنلاین متصل" else "آماده اتصال", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF102238),
            border = BorderStroke(1.dp, Color(0xFF24445B))
        ) {
            Box {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF1D7180).copy(alpha = .25f), Color.Transparent), Offset(size.width * .8f, size.height * .1f), size.width * .8f),
                        size.width * .8f, Offset(size.width * .8f, size.height * .1f))
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 17.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("NEURAL CORE", color = Cyan, fontSize = 9.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    BrainAvatar(busy)
                    Text(if (busy) "در حال تحلیل و تصمیم‌گیری" else "آماده برای دریافت هدف", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text(status, color = Muted, fontSize = 10.sp, maxLines = 1)
                    Spacer(Modifier.height(13.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        CorePill("PLAN", true)
                        CorePill("ACT", busy)
                        CorePill("LEARN", false)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("حافظه بلندمدت", "$memoryCount", "ذخیره", Icons.Default.Memory, Modifier.weight(1f))
            MetricCard("هوش آنلاین", if (onlineReady) "متصل" else "آماده‌سازی", if (onlineReady) "بدون دانلود مدل" else "تنظیم اتصال در یک‌بار", Icons.Default.Bolt, Modifier.weight(1f))
        }

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("شروع یک مأموریت", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("GOAL INPUT", color = Muted, fontSize = 9.sp, letterSpacing = 1.2.sp)
            }
            Surface(color = Color(0xFF101F32), shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, Color(0xFF29465D))) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input, onValueChange = onInput, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("هدفت را بنویس؛ برنامه‌ریزی با هسته مرکزی...", color = Muted, fontSize = 12.sp) },
                        minLines = 2, maxLines = 4, colors = brainFieldColors(), shape = RoundedCornerShape(16.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("تحلیل  →  برنامه‌ریزی  →  اجرا", color = Muted, fontSize = 9.sp)
                        FilledIconButton(onClick = onSend, enabled = input.isNotBlank() && !busy,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Cyan, contentColor = Night),
                            modifier = Modifier.size(48.dp)) {
                            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Night, strokeWidth = 2.dp)
                            else Icon(Icons.Default.ArrowUpward, "اجرای مأموریت")
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("دسترسی سریع", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickAction("محاسبه", "یک محاسبه انجام بده", Modifier.weight(1f)) { onInput("این عبارت را محاسبه کن: 125 * (8 + 4)") }
                QuickAction("تحلیل هدف", "برایم برنامه‌ریزی کن", Modifier.weight(1f)) { onInput("برای رسیدن به هدفم یک برنامه مرحله‌ای طراحی کن و پیش‌نیازها را مشخص کن.") }
            }
        }

        if (conversation.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("گفت‌وگو با xinny", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                conversation.forEach { message ->
                    val fromUser = message.role == "user"
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = if (fromUser) Color(0xFF123C4A) else Color(0xFF102238),
                        shape = RoundedCornerShape(
                            topStart = 18.dp, topEnd = 18.dp,
                            bottomStart = if (fromUser) 18.dp else 5.dp,
                            bottomEnd = if (fromUser) 5.dp else 18.dp
                        ),
                        border = BorderStroke(1.dp, if (fromUser) Color(0xFF286274) else Color(0xFF24445B))
                    ) {
                        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(if (fromUser) "شما" else "xinny · هوش مصنوعی",
                                color = if (fromUser) Mint else Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Text(message.content, color = Color(0xFFE2EDF5), fontSize = 12.sp, lineHeight = 19.sp)
                        }
                    }
                }
            }
        } else if (!latestReply.isNullOrBlank()) {
            Text(latestReply, color = Color(0xFFD8E5F0), fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CorePill(label: String, active: Boolean) {
    Surface(color = if (active) Color(0xFF16414A) else Color(0xFF172A3D), shape = RoundedCornerShape(30.dp),
        border = BorderStroke(1.dp, if (active) Color(0xFF4CC8C0) else Color(0xFF29445A))) {
        Text(label, Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
            color = if (active) Mint else Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun MetricCard(title: String, value: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, color = Color(0xFF101F32), shape = RoundedCornerShape(19.dp),
        border = BorderStroke(1.dp, Color(0xFF233E55))) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, tint = Cyan, modifier = Modifier.size(19.dp))
            Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(title, color = Color(0xFFD1DFEA), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted, fontSize = 8.sp)
        }
    }
}

@Composable
private fun QuickAction(title: String, detail: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(modifier = modifier, onClick = onClick, color = Color(0xFF11253A),
        shape = RoundedCornerShape(17.dp), border = BorderStroke(1.dp, Color(0xFF28465D))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = Muted, fontSize = 9.sp)
        }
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
