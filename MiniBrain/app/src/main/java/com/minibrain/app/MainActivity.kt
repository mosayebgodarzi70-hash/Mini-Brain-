package com.minibrain.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.minibrain.app.ai.BrainEngine
import com.minibrain.app.ai.LiteRtLocalBrain
import com.minibrain.app.ai.LocalModelManager
import com.minibrain.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        setContent { MiniBrainApp(dao, engine, prefs.getString("url", "") ?: "", prefs.getString("model", "") ?: "", prefs.getString("key", "") ?: "", ::saveSettings) }
    }
    private fun saveSettings(url: String, model: String, key: String) {
        prefs.edit().putString("url", url).putString("model", model).putString("key", key).apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MiniBrainApp(dao: BrainDao, engine: BrainEngine, initialUrl: String, initialModel: String, initialKey: String,
                         saveSettings: (String, String, String) -> Unit) {
    val context = LocalContext.current
    val localBrain = remember { LiteRtLocalBrain() }
    DisposableEffect(Unit) { onDispose { localBrain.close() } }
    val messages by dao.observeMessages().collectAsState(initial = emptyList())
    val memories by dao.observeMemories().collectAsState(initial = emptyList())
    var tab by remember { mutableStateOf(0) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("آماده؛ حالت ترکیبی") }
    var url by remember { mutableStateOf(initialUrl) }
    var model by remember { mutableStateOf(initialModel) }
    var apiKey by remember { mutableStateOf(initialKey) }
    var newMemory by remember { mutableStateOf("") }
    var localModelInstalled by remember { mutableStateOf(LocalModelManager.isDownloaded(context)) }
    var localModelReady by remember { mutableStateOf(false) }
    var localModelBusy by remember { mutableStateOf(false) }
    var localModelProgress by remember { mutableIntStateOf(0) }
    var localModelStatus by remember { mutableStateOf(if (localModelInstalled) "مدل روی گوشی موجود است؛ برای فعال‌سازی بزن." else "مدل آفلاین هنوز نصب نشده است.") }
    val scope = rememberCoroutineScope()
    MaterialTheme(colorScheme = darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF69B9F0), secondary = androidx.compose.ui.graphics.Color(0xFF80CBC4))) {
        Scaffold(topBar = {
            TopAppBar(title = { Column { Text("Mini Brain", fontWeight = FontWeight.Bold); Text("دستیار کوچک با حافظه پایدار", style = MaterialTheme.typography.labelSmall) } },
                actions = { IconButton(onClick = { tab = 2 }) { Icon(Icons.Default.Settings, "تنظیمات") } })
        }, bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("گفت‌وگو") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Psychology, null) }, label = { Text("حافظه") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("تنظیمات") })
            }
        }) { padding ->
            when (tab) {
                0 -> Column(Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(status, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.labelMedium)
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (messages.isEmpty()) item { Text("سلام! من Mini Brain هستم. می‌توانی با من گفت‌وگو کنی یا اطلاعاتی را در بخش حافظه ثبت کنی.", modifier = Modifier.padding(12.dp)) }
                        items(messages, key = { it.id }) { msg ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (msg.role == "user") Arrangement.End else Arrangement.Start) {
                                Surface(color = if (msg.role == "user") MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(16.dp), modifier = Modifier.widthIn(max = 310.dp)) {
                                    Text(msg.content, modifier = Modifier.padding(12.dp))
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f), placeholder = { Text("پیامت را بنویس...") }, maxLines = 4)
                        Spacer(Modifier.width(8.dp))
                        IconButton(enabled = !busy && input.isNotBlank(), onClick = {
                            val question = input.trim(); input = ""; busy = true
                            scope.launch {
                                dao.addMessage(ChatMessage(role = "user", content = question))
                                val saved = dao.recentMemories().map { it.content }
                                val answer = try {
                                    when {
                                        localModelReady -> {
                                            status = "پاسخ از مدل هوش مصنوعی داخل گوشی؛ بدون اینترنت"
                                            val memoryContext = saved.joinToString("\n• ", prefix = "حافظه مرتبط کاربر:\n• ")
                                            localBrain.reply("$memoryContext\n\nدرخواست کاربر: $question")
                                        }
                                        url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() -> withContext(Dispatchers.IO) {
                                            try {
                                                engine.onlineReply(url, apiKey, model, question, saved).also { status = "پاسخ از موتور آنلاین" }
                                            } catch (e: Exception) {
                                                status = "اتصال آنلاین ناموفق؛ پاسخ محلی ساده"
                                                engine.localReply(question, saved) + "\n\nعلت عدم اتصال: ${e.message ?: "خطای نامشخص"}"
                                            }
                                        }
                                        else -> {
                                            status = "مدل زبانی نصب نشده؛ حالت محلی ساده"
                                            engine.localReply(question, saved)
                                        }
                                    }
                                } catch (e: Exception) {
                                    if (url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()) {
                                        status = "مدل محلی خطا داد؛ تلاش با موتور آنلاین"
                                        withContext(Dispatchers.IO) {
                                            runCatching { engine.onlineReply(url, apiKey, model, question, saved) }
                                                .getOrElse { "مدل محلی و موتور آنلاین در دسترس نیستند. خطای محلی: ${e.message ?: "نامشخص"}؛ خطای آنلاین: ${it.message ?: "نامشخص"}" }
                                        }
                                    } else {
                                        status = "خطا در مدل محلی؛ بازگشت به حالت پایه"
                                        engine.localReply(question, saved) + "\n\nخطای مدل محلی: ${e.message ?: "خطای نامشخص"}"
                                    }
                                }
                                dao.addMessage(ChatMessage(role = "assistant", content = answer)); busy = false
                            }
                        }) { if (busy) CircularProgressIndicator(Modifier.size(22.dp)) else Icon(Icons.Default.Send, "ارسال") }
                    }
                }
                1 -> Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    Text("حافظه پایدار", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("اطلاعاتی که اینجا ثبت می‌کنی روی گوشی ذخیره می‌شود.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = newMemory, onValueChange = { newMemory = it }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("یک نکته برای به خاطر سپردن") }, minLines = 2)
                    Button(onClick = { if (newMemory.isNotBlank()) scope.launch { dao.addMemory(Memory(content = newMemory.trim())); newMemory = "" } }, enabled = newMemory.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("ذخیره در حافظه") }
                    LazyColumn(Modifier.fillMaxSize().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(memories, key = { it.id }) { memory ->
                            ElevatedCard { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(memory.content, Modifier.weight(1f))
                                IconButton(onClick = { scope.launch { dao.deleteMemory(memory.id) } }) { Icon(Icons.Default.Delete, "حذف") }
                            } }
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("هوش مصنوعی محلی روی گوشی", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("مدل Qwen3 با حجم تقریبی 329 مگابایت روی گوشی اجرا می‌شود. پس از دریافت اولیه، برای پاسخ‌گویی محلی اینترنت لازم نیست.", style = MaterialTheme.typography.bodySmall)
                    Text(localModelStatus, style = MaterialTheme.typography.bodyMedium)
                    if (localModelBusy) {
                        LinearProgressIndicator(progress = localModelProgress / 100f, modifier = Modifier.fillMaxWidth())
                        Text("دریافت مدل: $localModelProgress٪", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        enabled = !localModelBusy,
                        onClick = {
                            localModelBusy = true
                            localModelStatus = if (localModelInstalled) "در حال بارگذاری مدل در حافظه گوشی..." else "در حال دریافت مدل از اینترنت..."
                            scope.launch {
                                try {
                                    val modelFile = if (localModelInstalled) LocalModelManager.modelFile(context) else
                                        LocalModelManager.download(context) { percent -> localModelProgress = percent }
                                    localModelInstalled = true
                                    localModelStatus = "مدل دریافت شد؛ در حال آماده‌سازی موتور محلی..."
                                    localBrain.load(modelFile.absolutePath)
                                    localModelReady = true
                                    localModelStatus = "مدل محلی فعال است. اکنون می‌توانی بدون اینترنت گفت‌وگو کنی."
                                    status = "مدل هوش مصنوعی آفلاین آماده است"
                                } catch (e: Exception) {
                                    localModelReady = false
                                    localModelStatus = "فعال‌سازی ناموفق: ${e.message ?: "خطای نامشخص"}"
                                } finally { localModelBusy = false }
                            }
                        }, modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, null); Spacer(Modifier.width(8.dp))
                        Text(if (localModelInstalled) "فعال‌سازی مدل آفلاین" else "دریافت و نصب مدل آفلاین (حدود 329MB)")
                    }
                    if (localModelReady) {
                        Text("مدل محلی فعال است و در اولویت پاسخ‌گویی قرار دارد.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    }
                    Divider()
                    Text("اتصال اختیاری به موتور آنلاین", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("اگر مدل محلی فعال نباشد، برنامه می‌تواند از API سازگار با OpenAI Chat Completions استفاده کند. آدرس باید HTTPS باشد.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("آدرس پایه API") }, placeholder = { Text("https://your-provider.example") }, singleLine = true)
                    OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text("نام مدل") }, singleLine = true)
                    OutlinedTextField(apiKey, { apiKey = it }, modifier = Modifier.fillMaxWidth(), label = { Text("کلید API") }, singleLine = true)
                    Button(onClick = { saveSettings(url.trim(), model.trim(), apiKey.trim()); status = "تنظیمات ذخیره شد" }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Save, null); Spacer(Modifier.width(8.dp)); Text("ذخیره تنظیمات") }
                    OutlinedButton(onClick = { scope.launch { dao.clearMessages(); status = "گفت‌وگو پاک شد" } }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.DeleteSweep, null); Spacer(Modifier.width(8.dp)); Text("پاک کردن تاریخچه گفت‌وگو") }
                    Text("کلید API با فضای رمزگذاری‌شده اندروید ذخیره می‌شود. برای امنیت بیشتر، کلید شخصی را فقط در گوشی خودت وارد کن.", style = MaterialTheme.typography.bodySmall)
                    Text("نسخه 0.3.0 • حافظه محلی + مدل زبانی آفلاین + موتور آنلاین اختیاری", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}