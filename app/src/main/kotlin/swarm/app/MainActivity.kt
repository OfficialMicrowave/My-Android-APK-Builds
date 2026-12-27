package swarm.app

import android.content.*
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import swarm.core.*

private const val CHATGPT = "com.openai.chatgpt"
private val STATES = listOf("В очереди", "Выполняется / ждёт вас", "Пауза", "Готово", "Ошибка", "Остановлен")

class MainActivity : ComponentActivity() {
    private val app get() = application as SwarmApp
    private var tick by mutableIntStateOf(0)
    private var current by mutableIntStateOf(0)
    private var draft by mutableStateOf("")
    private var sheet by mutableStateOf("")
    private var theme by mutableIntStateOf(0)
    private var confirm by mutableStateOf<(() -> Unit)?>(null)
    private var follow = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        theme = app.prefs.getInt("theme", 0)
        current = state?.getInt("c") ?: 0
        draft = state?.getString("d") ?: ""
        if (state == null) receive(intent)
        setContent {
            val baseConfiguration = LocalConfiguration.current
            val effectiveConfiguration = remember(baseConfiguration, theme) {
                if (theme == 0) baseConfiguration else {
                    val nightBits = if (theme == 2) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    Configuration(baseConfiguration).apply {
                        uiMode = (baseConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
                    }
                }
            }
            CompositionLocalProvider(LocalConfiguration provides effectiveConfiguration) {
                val dark = isSystemInDarkTheme()
                LaunchedEffect(dark) {
                    val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    bars.isAppearanceLightStatusBars = !dark
                    bars.isAppearanceLightNavigationBars = !dark
                }
                GlasmioTheme { Screen() }
            }
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out); out.putInt("c", current); out.putString("d", draft)
    }
    override fun onStart() {
        super.onStart()
        app.coordinator.listener = Runnable { runOnUiThread { tick++; advance(); syncWorkService() } }
        tick++
        syncWorkService()
    }

    /** Start foreground execution only for API-backed work; manual relay waits for user input. */
    private fun syncWorkService() {
        val intent = Intent(this, SwarmWorkService::class.java)
        if (app.mode() != SwarmApp.MANUAL && app.swarm.hasRunnableWork()) {
            if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && !app.prefs.getBoolean("notificationPermissionAsked", false)) {
                app.prefs.edit().putBoolean("notificationPermissionAsked", true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 5601)
            }
            try {
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            } catch (_: RuntimeException) {
                // Android may reject a start after the activity has already left the foreground.
                // The persisted run will be recovered on the next app launch.
            }
        } else stopService(intent)
    }
    override fun onStop() {
        app.coordinator.listener = Runnable {}
        // Never block Android's main thread while waiting for disk I/O.
        Thread({ app.coordinator.flush(); app.swarm.flushStorage() }, "swarm-flush-on-stop").apply { isDaemon = true }.start()
        super.onStop()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(i: Intent) {
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { deliver(it.toString(), 0, true) }
        }
    }
    private fun toast(s: String?) = android.widget.Toast.makeText(this, s ?: "Ошибка", android.widget.Toast.LENGTH_LONG).show()
    private fun running() = app.swarm.snapshotSummaries().filter { it.state() == AgentSession.State.RUNNING }
    /** После принятого ответа переходим к следующему ожидающему агенту. */
    private fun advance() {
        if (!follow || running().any { it.id == current }) return
        val next = running().firstOrNull()
        if (next != null) { current = next.id; follow = false }
        else if (!app.coordinator.busy()) { current = 0; follow = false }
    }
    private fun deliver(text: String, expected: Int, externalShare: Boolean = false) {
        if (text.length > 50000) return toast("Ответ слишком большой: максимум 50 000 символов")
        val active = running()
        // A share target may omit the marker. In manual mode there is only one
        // outstanding request, so route it there and require explicit confirmation.
        val id = ManualRelay.resolveAgentId(text, expected, active)
        if (id == 0) return toast("Не удалось определить агента. Откройте его чат и вставьте ответ там.")
        val target = active.firstOrNull { it.id == id } ?: return toast("Нет агента, ожидающего этот ответ")
        val submit = { if (app.manual.submit(id, target.run(), ManualRelay.clean(text))) follow = true else toast("Агент пока не ждёт ответ") }
        when (ManualRelay.check(target, text)) {
            ManualRelay.Check.OK -> if (externalShare) confirm = submit else submit()
            ManualRelay.Check.NO_TAG -> confirm = submit
            ManualRelay.Check.IS_PROMPT -> toast("В буфере само задание, а не ответ")
            ManualRelay.Check.EMPTY -> toast("Ответ пуст")
            else -> toast("Это ответ другого агента или старый ответ")
        }
    }
    private val clipboard get() = getSystemService(ClipboardManager::class.java)
    private fun copy(s: String) = clipboard.setPrimaryClip(ClipData.newPlainText("swarm", s))
    private fun paste(id: Int) =
        deliver(clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: "", id)
    private fun openChatGpt(prompt: String) {
        copy(prompt)
        try {
            startActivity(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prompt).setPackage(CHATGPT))
        } catch (e: ActivityNotFoundException) {
            // Some ChatGPT releases do not expose a text/plain share activity.
            // Launch the installed app and leave the prompt on the clipboard.
            val launch = packageManager.getLaunchIntentForPackage(CHATGPT)
            if (launch != null) {
                try { startActivity(launch) }
                catch (x: ActivityNotFoundException) { toast(x.message) }
            } else {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/"))) }
                catch (x: ActivityNotFoundException) { toast(x.message) }
            }
        }
    }
    private fun send() {
        val text = draft.trim()
        if (text.isEmpty()) return
        if (text.length > 50000) return toast("Сообщение слишком большое: максимум 50 000 символов")
        try {
            if (current == 0) {
                app.coordinator.submit(text, app.prefs.getInt("count", 5), app.prefs.getBoolean("competing", false))
                // In manual mode the planner is a service agent. It must become the
                // visible conversation immediately, otherwise the coordinator appears
                // to think forever while its ChatGPT/answer controls stay hidden.
                if (app.mode() == SwarmApp.MANUAL) {
                    follow = true
                    advance()
                }
            } else app.swarm.send(current, text)
            draft = ""; tick++; syncWorkService()
        } catch (e: RuntimeException) { toast(e.message) }
    }
    private fun export() {
        val limit = 100000
        val text = StringBuilder(minOf(limit, 16384))
        fun appendBounded(value: String) {
            if (text.length >= limit) return
            val remaining = limit - text.length
            if (value.length <= remaining) text.append(value) else text.append(value, 0, remaining)
        }
        appendBounded("# GPT Swarm\n\n")
        for (message in app.coordinator.chat()) {
            appendBounded(message + "\n\n")
            if (text.length >= limit) break
        }
        if (text.length < limit) for (summary in app.swarm.snapshotSummaries()) {
            val full = app.swarm.agentSnapshot(summary.id) ?: continue
            appendBounded("\n\n## Агент ${full.id}: ${full.task}\n\n")
            for (message in full.history()) {
                appendBounded(message + "\n\n")
                if (text.length >= limit) break
            }
            if (text.length >= limit) break
        }
        if (text.length >= limit) {
            val marker = "\n\n[Экспорт сокращён до 100 000 символов]"
            val start = (limit - marker.length).coerceAtLeast(0)
            if (text.length > start) text.setLength(start)
            text.append(marker)
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.toString()), "Экспорт"))
    }

    @Composable
    private fun Screen() {
        val colors = GlasmioTheme.colors
        val agents = remember(tick) { app.swarm.snapshotSummaries() }
        val agent = remember(tick, current) { if (current == 0) null else app.swarm.agentSnapshot(current) }
        val history = remember(tick, current) { agent?.history()?.toList() ?: app.coordinator.chat() }
        LaunchedEffect(tick, current, agents.size) {
            if (current != 0 && agents.none { it.id == current }) current = 0
        }
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        val list = rememberLazyListState()
        var bottom by remember { mutableIntStateOf(0) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val stream = contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("Не удалось открыть файл")
                        stream.reader(Charsets.UTF_8).use { r ->
                            val limit = 50_000
                            val buf = CharArray(8192)
                            val out = StringBuilder()
                            var truncated = false
                            while (out.length < limit) {
                                val wanted = minOf(buf.size, limit - out.length)
                                val n = r.read(buf, 0, wanted)
                                if (n < 0) break
                                out.append(buf, 0, n)
                            }
                            if (r.read() != -1) truncated = true
                            "\n" + out + if (truncated) "\n\n[Файл обрезан: превышен лимит 50 000 символов]" else ""
                        }
                    }
                    if (draft.length + imported.length > 50000) toast("Файл не добавлен: вместе с текущим текстом превышается лимит 50 000 символов")
                    else draft += imported
                } catch (e: Exception) { toast(e.message) }
            }
        }
        LaunchedEffect(current, history.size) { if (history.isNotEmpty()) list.animateScrollToItem(history.size - 1) }
        BackHandler(drawer.isOpen || current != 0) {
            if (drawer.isOpen) scope.launch { drawer.close() } else current = 0
        }
        fun open(id: Int) { current = id; scope.launch { drawer.close() } }

        ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(drawerContainerColor = colors.groupedBackground) {
                var query by remember { mutableStateOf("") }
                GlasmioTextField(query, { query = it }, Modifier.fillMaxWidth().padding(12.dp), placeholder = "Поиск")
                NavigationDrawerItem({ Text("Координатор") }, current == 0, { open(0) })
                NavigationDrawerItem({ Text("Swarm Control") }, false, { sheet = "swarm"; scope.launch { drawer.close() } })
                NavigationDrawerItem({ Text("Files & Git") }, false, { sheet = "files"; scope.launch { drawer.close() } })
                LazyColumn(Modifier.weight(1f)) {
                    items(agents.filter { a -> app.swarm.matchesQuery(a.id, query) }, key = { it.id }) { a ->
                        NavigationDrawerItem({ Text("${a.id}. ${a.task}", maxLines = 1) }, current == a.id, { open(a.id) })
                    }
                }
                NavigationDrawerItem({ Text("Настройки") }, false, { sheet = "settings"; scope.launch { drawer.close() } })
            }
        }) {
            GlasmioBackdropHost(Modifier.fillMaxSize(), sampledContent = {
                Box(Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().padding(top = 60.dp)) {
                    if (history.isEmpty()) Text("Чем займётся рой?", Modifier.align(Alignment.Center), color = colors.content,
                        style = MaterialTheme.typography.headlineSmall)
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, with(LocalDensity.current) { bottom.toDp() } + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(history, key = { i, _ -> "$current-$i" }) { _, line ->
                            val mine = line.startsWith("Вы: ") || (current != 0 && line.startsWith("Координатор: "))
                            val body = line.substringAfter(": ")
                            Column(Modifier.fillMaxWidth().animateItem(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                                if (mine) GlasmioMessageBubble(outgoing = true, modifier = Modifier.widthIn(max = 320.dp)) { Text(body) }
                                else {
                                    Markdown(body)
                                    TextButton({ copy(body) }) { Text("Копировать") }
                                }
                            }
                        }
                    }
                }
            }, overlayContent = { backdrop ->
                Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlasmioIconButton({ scope.launch { drawer.open() } }) { Text("☰", color = colors.content) }
                    Text(if (agent == null) "GPT Swarm" else "Агент ${agent.id}", Modifier.weight(1f).padding(horizontal = 12.dp),
                        color = colors.content, fontWeight = FontWeight.SemiBold)
                    if (app.coordinator.busy()) CircularProgressIndicator(
                        modifier = Modifier.padding(end = 8.dp).size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    GlasmioIconButton({ sheet = "swarm" }) { Text("⌘", color = colors.content) }
                }
                Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding()
                    .onSizeChanged { bottom = it.height }.padding(10.dp)) {
                    if (app.mode() == SwarmApp.MOCK) Text("Тест: это не ответы ИИ", color = colors.content)
                    val waiting = if (app.mode() == SwarmApp.MANUAL) agents.firstOrNull { it.state() == AgentSession.State.RUNNING } else null
                    if (waiting != null && waiting.id != current) GlasmioButton({ current = waiting.id }) { Text("▶ Ваш ход: агент ${waiting.id}") }
                    if (agent != null) Actions(agent)
                    GlassSurface(Modifier.fillMaxWidth().animateContentSize(), backdrop = backdrop) {
                        Column(Modifier.padding(12.dp)) {
                            Box(Modifier.fillMaxWidth().padding(4.dp)) {
                                if (draft.isEmpty()) Text("Сообщение", color = colors.content.copy(alpha = 0.5f))
                                BasicTextField(draft, { draft = it }, Modifier.fillMaxWidth(), maxLines = 6,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.content),
                                    cursorBrush = SolidColor(colors.accent))
                            }
                            Row {
                                TextButton({ picker.launch("text/*") }) { Text("＋") }
                                Spacer(Modifier.weight(1f))
                                TextButton({ haptic.performHapticFeedback(HapticFeedbackType.LongPress); send() }, enabled = draft.isNotBlank()) { Text("↑") }
                            }
                        }
                    }
                }
                // The sheet consumes LocalBlurBackdrop, so it must remain inside this host.
                GlasmioBottomSheet(visible = sheet.isNotEmpty(), onDismissRequest = { sheet = "" }) {
                    when (sheet) {
                        "swarm" -> Swarm(agents)
                        "files" -> FilesGitPanel()
                        "settings" -> Settings()
                        else -> Unit
                    }
                }
            })
        }
        confirm?.let { action ->
            AlertDialog({ confirm = null }, confirmButton = { TextButton({ action(); confirm = null }) { Text("Да") } },
                dismissButton = { TextButton({ confirm = null }) { Text("Отмена") } },
                text = { Text("Подтвердить? Проверьте, что это действительно ответ для выбранного агента.") })
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Actions(a: AgentSession) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val s = a.state()
        if (s == AgentSession.State.RUNNING && app.mode() == SwarmApp.MANUAL) {
            Text("Ручной режим: откройте задание в ChatGPT, затем верните ответ кнопкой «Вставить ответ» или через «Поделиться».")
            Chip("В ChatGPT") { openChatGpt(ManualRelay.prompt(a)) }
            Chip("Копировать задание") { copy(ManualRelay.prompt(a)) }
            Chip("Вставить ответ") { paste(a.id) }
        }
        if (s == AgentSession.State.RUNNING || s == AgentSession.State.QUEUED) {
            Chip("Пауза") { app.swarm.pause(a.id) }
            Chip("Стоп") { app.swarm.stop(a.id) }
        } else if (s != AgentSession.State.DONE) Chip("Продолжить") { app.swarm.resume(a.id) }
        if (s != AgentSession.State.RUNNING) Chip("Чужие результаты") { app.coordinator.share(a.id) }
        Chip("Удалить") { confirm = { app.swarm.remove(a.id); current = 0 } }
    }
    @Composable
    private fun Chip(label: String, onClick: () -> Unit) = AssistChip(onClick, { Text(label) })

    @Composable
    private fun ColumnScope.Swarm(agents: List<AgentSession>) {
        val userAgents = agents.filterNot { it.service() }
        val done = userAgents.count { it.state() == AgentSession.State.DONE }
        var task by remember { mutableStateOf("") }
        LazyColumn(Modifier.weight(1f, fill = false).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Агентов: ${userAgents.size} · готово: $done · активны: ${userAgents.count { it.state() == AgentSession.State.RUNNING }}" +
                    " · ошибки: ${userAgents.count { it.state() == AgentSession.State.FAILED }}")
                LinearProgressIndicator(
                    progress = { if (userAgents.isEmpty()) 0f else done.toFloat() / userAgents.size },
                    modifier = Modifier.fillMaxWidth(),
                )
                app.swarm.storageError?.let { Text("Ошибка сохранения: $it") }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Пауза") { app.swarm.pause() }
                    Chip("Продолжить") { app.swarm.resume() }
                    Chip("Остановить всё") { app.coordinator.stopAll() }
                    Chip("Свести") { app.coordinator.synthesizeNow() }
                    Chip("Очистить") { sheet = ""; confirm = { app.coordinator.clear(); current = 0; tick++ } }
                }
                GlasmioTextField(task, { task = it }, Modifier.fillMaxWidth(), placeholder = "Задача нового агента")
                Chip("Создать агента") {
                    if (task.isNotBlank()) try { app.swarm.create("Выполни задачу.", task.trim()); task = "" }
                    catch (e: RuntimeException) { toast(e.message) }
                }
            }
            items(agents, key = { it.id }) { a ->
                Card(onClick = { current = a.id; sheet = "" }, modifier = Modifier.fillMaxWidth().animateItem()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("🤖 Агент ${a.id} · ${STATES[a.state().ordinal]}", fontWeight = FontWeight.SemiBold)
                            Text(a.task, maxLines = 2)
                            a.history().lastOrNull()?.let { Text(it, maxLines = 2, style = MaterialTheme.typography.bodySmall) }
                        }
                        if (a.state() == AgentSession.State.RUNNING) CircularProgressIndicator(
                            modifier = Modifier.size(20.dp), strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Settings() = Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val p = app.prefs
        var mode by remember { mutableIntStateOf(app.mode()) }
        val keyLoad = remember { runCatching { Secrets.load(p) } }
        LaunchedEffect(keyLoad.isFailure) { keyLoad.exceptionOrNull()?.let { toast(it.message) } }
        val values = remember {
            mutableStateMapOf("count" to p.getInt("count", 5).toString(), "parallel" to p.getInt("parallel", 5).toString(),
                "lurl" to p.getString("lurl", "http://127.0.0.1:11434/v1")!!, "lmodel" to p.getString("lmodel", "")!!,
                "url" to p.getString("url", "")!!, "model" to p.getString("model", "")!!,
                "apiType" to p.getString("apiType", "auto")!!, "key" to keyLoad.getOrDefault(""))
        }
        var competing by remember { mutableStateOf(p.getBoolean("competing", false)) }
        var models by remember { mutableStateOf(listOf<String>()) }
        val scope = rememberCoroutineScope()
        @Composable fun field(name: String, label: String) = GlasmioTextField(values[name]!!, { values[name] = it },
            Modifier.fillMaxWidth(), placeholder = label,
            visualTransformation = if (name == "key") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)

        listOf(SwarmApp.MANUAL to "ChatGPT Free (вручную)", SwarmApp.LOCAL to "Локальная модель",
            SwarmApp.SERVER to "Дополнительный API", SwarmApp.MOCK to "Тест (не ИИ)").forEach { (id, label) ->
            FilterChip(mode == id, { mode = id }, { Text(label) })
        }
        Text("Агентов (1–50)"); field("count", "5")
        Text("Параллельно (в ручном режиме всегда 1)"); field("parallel", "5")
        FilterChip(competing, { competing = !competing }, { Text("Конкурирующие решения") })
        if (mode == SwarmApp.LOCAL) {
            field("lurl", "Адрес …/v1"); field("lmodel", "Модель")
            Chip("Проверить и показать модели") {
                scope.launch {
                    models = emptyList()
                    try { models = withContext(Dispatchers.IO) { HttpProvider.models(values["lurl"]!!) } }
                    catch (e: Exception) { toast(e.message) }
                }
            }
            models.forEach { m -> Chip(m) { values["lmodel"] = m } }
        }
        if (mode == SwarmApp.SERVER) {
            field("url", "Адрес API")
            Text("Формат API")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("auto" to "Авто", "openai" to "OpenAI", "anthropic" to "Claude", "gemini" to "Gemini").forEach { (id, label) ->
                    FilterChip(values["apiType"] == id, { values["apiType"] = id }, { Text(label) })
                }
            }
            field("model", "Модель")
            field("key", "API-ключ")
        }
        Text("Тема")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Системная", "Светлая", "Тёмная").forEachIndexed { i, label ->
                FilterChip(theme == i, { theme = i; p.edit().putInt("theme", i).apply() }, { Text(label) })
            }
        }
        GlasmioButton({
            if (mode == SwarmApp.LOCAL || mode == SwarmApp.SERVER) {
                val endpoint = values[if (mode == SwarmApp.LOCAL) "lurl" else "url"]!!.trim()
                val selectedModel = values[if (mode == SwarmApp.LOCAL) "lmodel" else "model"]!!.trim()
                if (endpoint.isBlank() || selectedModel.isBlank()) {
                    toast("Укажите адрес сервера и название модели")
                    return@GlasmioButton
                }
                try {
                    val parsed = Uri.parse(endpoint)
                    if (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()
                        || parsed.userInfo != null || parsed.query != null || parsed.fragment != null
                        || (parsed.port != -1 && parsed.port !in 1..65535)) {
                        toast("Адрес должен быть корректным http(s) URL без логина, query и fragment")
                        return@GlasmioButton
                    }
                    val host = parsed.host!!.lowercase()
                    val loopback = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
                    if (parsed.scheme == "http" && !loopback) {
                        toast("Для удалённого сервера нужен HTTPS. HTTP разрешён только для localhost")
                        return@GlasmioButton
                    }
                } catch (_: Exception) {
                    toast("Некорректный адрес сервера")
                    return@GlasmioButton
                }
            }
            val countInput = values["count"]!!.toIntOrNull()
            val parallelInput = values["parallel"]!!.toIntOrNull()
            if (countInput == null || countInput !in 1..50 || parallelInput == null || parallelInput !in 1..50) {
                toast("Количество агентов и параллельность должны быть от 1 до 50")
                return@GlasmioButton
            }
            val count = countInput
            val parallel = parallelInput
            val edit = p.edit().putInt("mode", mode).putInt("count", count).putInt("parallel", parallel).putBoolean("competing", competing)
            listOf("lurl", "lmodel", "url", "model", "apiType").forEach { edit.putString(it, values[it]!!.trim()) }
            // Prepare encryption before pausing; commit key and all settings atomically.
            if (mode == SwarmApp.SERVER) try { Secrets.put(edit, values["key"]!!.trim()) }
            catch (e: Exception) { toast("Не удалось зашифровать API-ключ: ${e.message}"); return@GlasmioButton }
            var saved = false
            try {
                // Provider settings are read when each request starts; active requests
                // keep their original provider. No global pause/resume is necessary.
                if (!edit.commit()) throw IllegalStateException("Android не подтвердил сохранение настроек")
                app.swarm.setParallel(if (mode == SwarmApp.MANUAL) 1 else parallel)
                saved = true
            } catch (e: Exception) {
                toast("Не удалось сохранить настройки: ${e.message}")
            }
            if (saved) sheet = ""
        }) { Text("Сохранить") }
        Chip("Экспорт истории") { export() }
    }

    /** Блоки ``` и **жирный**. */
    @Composable
    private fun Markdown(source: String) = Column {
        source.split("```").forEachIndexed { i, block ->
            if (i % 2 == 1) Card(Modifier.fillMaxWidth()) {
                TextButton({ copy(block.substringAfter('\n').trim()) }) { Text("Копировать код") }
                Text(block.substringAfter('\n').trimEnd(), Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), fontFamily = FontFamily.Monospace)
            } else if (block.isNotBlank()) SelectionContainer {
                Text(buildAnnotatedString {
                    block.trim().split("**").forEachIndexed { j, part ->
                        if (j % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
                    }
                }, color = GlasmioTheme.colors.content)
            }
        }
    }
}
