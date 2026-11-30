package com.darren.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import java.io.File

enum class Screen { Chat, Calc, Todo, Notes, Settings, About, Terms }
val seeds = listOf("Ocean" to Color(0xFF1E88E5), "Forest" to Color(0xFF2E7D32), "Sunset" to Color(0xFFEF6C00),
    "Berry" to Color(0xFFAD1457), "Mono" to Color(0xFF616161))

class MainActivity : ComponentActivity() {
    private val vm: Vm by viewModels()
    private var wasStopped = false
    override fun onStop() { super.onStop(); wasStopped = true }
    override fun onStart() { super.onStart(); if (wasStopped) { wasStopped = false; vm.onReturn() } }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { DarrenTheme { Root(vm) } }
    }
}

@Composable
fun DarrenTheme(content: @Composable () -> Unit) {
    val p = App.prefs
    val dark = when (p.dark.value) { 1 -> false; 2 -> true; else -> androidx.compose.foundation.isSystemInDarkTheme() }
    val seed = seeds[p.theme.value.coerceIn(0, seeds.lastIndex)].second
    val scheme = if (dark) darkColorScheme(primary = seed, primaryContainer = seed.copy(alpha = .35f), secondary = seed)
    else lightColorScheme(primary = seed, primaryContainer = seed.copy(alpha = .18f), secondary = seed)
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun Root(vm: Vm) {
    val p = vm.prefs
    var screen by remember { mutableStateOf(if (p.terms.value) Screen.Chat else Screen.Terms) }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(p.notif.value) {
        if (p.notif.value && Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        NudgeWorker.schedule(App.i, p.notif.value)
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            if (p.bg.value.isNotEmpty() && File(p.bg.value).exists()) {
                val bmp = remember(p.bg.value) { BitmapFactory.decodeFile(p.bg.value)?.asImageBitmap() }
                if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = .55f)))
            }
            when (screen) {
                Screen.Terms -> TermsScreen(first = !p.terms.value, onAccept = { p.terms.value = true; screen = Screen.Chat }, onBack = { screen = Screen.Settings })
                Screen.Chat -> ChatScreen(vm) { screen = it }
                Screen.Calc -> CalcScreen { screen = Screen.Chat }
                Screen.Todo -> TodoScreen(vm) { screen = Screen.Chat }
                Screen.Notes -> NotesScreen(vm) { screen = Screen.Chat }
                Screen.Settings -> SettingsScreen(vm, { screen = Screen.Chat }) { screen = it }
                Screen.About -> AboutScreen { screen = Screen.Settings }
            }
            if (p.terms.value && p.name.value.isBlank()) NameDialog { p.name.value = it }
        }
    }
}

@Composable
fun NameDialog(onSave: (String) -> Unit) {
    var n by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = {}, title = { Text("Welcome to Darren Ai") },
        text = { Column { Text("What's your name?"); OutlinedTextField(n, { n = it }, singleLine = true) } },
        confirmButton = { TextButton(onClick = { if (n.isNotBlank()) onSave(n.trim()) }) { Text("Continue") } })
}

@Composable
fun TermsScreen(first: Boolean, onAccept: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
        Text("Terms & Conditions", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) { Text(TERMS.trim()) }
        if (first) Button(onClick = onAccept, Modifier.fillMaxWidth()) { Text("I accept") }
        else Button(onClick = onBack, Modifier.fillMaxWidth()) { Text("Back") }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(vm: Vm, nav: (Screen) -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val msgs by vm.messages.collectAsState()
    val chats by vm.chats.collectAsState()
    val cur by vm.chatId.collectAsState()
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    var delMsg by remember { mutableStateOf<Msg?>(null) }
    val list = rememberLazyListState()
    val online = vm.prefs.online.value
    LaunchedEffect(msgs.size, vm.streaming) { if (msgs.isNotEmpty() || vm.streaming != null) list.animateScrollToItem(maxOf(0, msgs.size)) }

    val docPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::attachDoc) }
    val imgPick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::attachImage) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { input = it }
    }

    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            Text("Darren Ai", Modifier.padding(16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            NavigationDrawerItem(label = { Text("New chat") }, icon = { Icon(Icons.Default.Add, null) }, selected = false,
                onClick = { vm.newChat(); scope.launch { drawer.close() } })
            HorizontalDivider()
            LazyColumn(Modifier.weight(1f)) {
                items(chats, key = { it.id }) { c ->
                    NavigationDrawerItem(label = { Text(c.title, maxLines = 1) }, selected = c.id == cur,
                        badge = { IconButton(onClick = { vm.deleteChat(c.id) }) { Icon(Icons.Default.Delete, "Delete chat") } },
                        onClick = { vm.openChat(c.id); scope.launch { drawer.close() } })
                }
            }
            HorizontalDivider()
            NavigationDrawerItem(label = { Text("Calculator") }, icon = { Icon(Icons.Default.Calculate, null) }, selected = false, onClick = { nav(Screen.Calc) })
            NavigationDrawerItem(label = { Text("To-do list") }, icon = { Icon(Icons.Default.Checklist, null) }, selected = false, onClick = { nav(Screen.Todo) })
            NavigationDrawerItem(label = { Text("Notes") }, icon = { Icon(Icons.Default.Notes, null) }, selected = false, onClick = { nav(Screen.Notes) })
            NavigationDrawerItem(label = { Text("Settings") }, icon = { Icon(Icons.Default.Settings, null) }, selected = false, onClick = { nav(Screen.Settings) })
        }
    }) {
        Scaffold(containerColor = Color.Transparent, topBar = {
            TopAppBar(title = { Text(if (online) "Darren Ai \u00b7 online" else "Darren Ai \u00b7 offline") },
                navigationIcon = { IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "Chats") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        }) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
                LazyColumn(Modifier.weight(1f).padding(horizontal = 10.dp), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(msgs, key = { it.id }) { m ->
                        val mine = m.role == "user"
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                            Surface(shape = RoundedCornerShape(16.dp), color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .92f),
                                modifier = Modifier.widthIn(max = 320.dp).combinedClickable(onClick = {}, onLongClick = { delMsg = m })) {
                                Text(m.text, Modifier.padding(12.dp), color = if (mine) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!mine && !m.text.startsWith("Welcome back") && m.options.isEmpty())
                                Text("AI makes mistakes.", fontSize = 11.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(start = 6.dp))
                            if (m.options.isNotEmpty()) {
                                val (a, b) = m.options.split("|").let { it[0] to it.getOrElse(1) { it[0] } }
                                Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Button(onClick = { vm.choose(m, a) }) { Text(a) }
                                    Button(onClick = { vm.choose(m, b) }) { Text(b) }
                                    OutlinedButton(onClick = { vm.choose(m, null) }) { Text("Never") }
                                }
                            }
                        }
                    }
                    if (vm.busy) item(key = "live") {
                        Column {
                            Text(vm.status.ifEmpty { "Darren Ai is thinking" } + "\u2026", fontSize = 12.sp, fontStyle = FontStyle.Italic)
                            vm.streaming?.takeIf { it.isNotBlank() }?.let {
                                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .92f), modifier = Modifier.widthIn(max = 320.dp)) {
                                    Text(it, Modifier.padding(12.dp))
                                }
                            }
                        }
                    }
                }
                if (vm.docName != null || vm.image != null)
                    AssistChip(onClick = { vm.clearAttach() }, label = { Text("${vm.docName ?: "image"}  \u2715") }, modifier = Modifier.padding(horizontal = 10.dp))
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { docPick.launch(arrayOf("application/pdf", "text/*", "application/json")) }) { Icon(Icons.Default.AttachFile, "Attach document") }
                    if (online && ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx))
                        IconButton(onClick = { imgPick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Default.Image, "Attach image") }
                    if (online) IconButton(onClick = {
                        voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
                    }) { Icon(Icons.Default.Mic, "Voice input") }
                    OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Message Darren Ai") }, maxLines = 4)
                    if (vm.busy) IconButton(onClick = { vm.stop() }) { Icon(Icons.Default.Stop, "Stop") }
                    else IconButton(onClick = { vm.send(input); input = "" }) { Icon(Icons.Default.Send, "Send") }
                }
            }
        }
    }
    delMsg?.let { m ->
        AlertDialog(onDismissRequest = { delMsg = null }, title = { Text("Delete this message?") },
            confirmButton = { TextButton(onClick = { vm.deleteMsg(m); delMsg = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { delMsg = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(containerColor = Color.Transparent, topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
    }) { Column(Modifier.padding(it).padding(12.dp).fillMaxSize(), content = content) }
}

@Composable
fun CalcScreen(onBack: () -> Unit) {
    var expr by remember { mutableStateOf("") }
    var res by remember { mutableStateOf("") }
    val keys = listOf("C", "\u232b", "(", ")", "7", "8", "9", "/", "4", "5", "6", "*", "1", "2", "3", "-", "0", ".", "^", "+", "sqrt(", "%", "pi", "=")
    Page("Calculator", onBack) {
        Text(expr.ifEmpty { "0" }, fontSize = 28.sp, modifier = Modifier.fillMaxWidth().padding(8.dp))
        Text(res, fontSize = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(8.dp))
        keys.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { k ->
                    Button(onClick = {
                        when (k) { "C" -> { expr = ""; res = "" }; "\u232b" -> expr = expr.dropLast(1); "=" -> res = Calc.eval(expr); else -> expr += k }
                    }, Modifier.weight(1f).height(56.dp)) { Text(k, fontSize = 18.sp) }
                }
            }
        }
    }
}

@Composable
fun TodoScreen(vm: Vm, onBack: () -> Unit) {
    val items by vm.todos.collectAsState()
    var t by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Page("To-do list (saved)", onBack) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(t, { t = it }, Modifier.weight(1f), placeholder = { Text("New task") }, singleLine = true)
            IconButton(onClick = { if (t.isNotBlank()) { scope.launch { vm.dao.addTodo(Todo(text = t.trim())) }; t = "" } }) { Icon(Icons.Default.Add, "Add") }
        }
        LazyColumn { items(items, key = { it.id }) { td ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(td.done, { scope.launch { vm.dao.updTodo(td.copy(done = it)) } })
                Text(td.text, Modifier.weight(1f))
                IconButton(onClick = { scope.launch { vm.dao.delTodo(td) } }) { Icon(Icons.Default.Delete, "Delete") }
            }
        } }
    }
}

@Composable
fun NotesScreen(vm: Vm, onBack: () -> Unit) {
    val items by vm.notes.collectAsState()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Page("Notes (database)", onBack) {
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), placeholder = { Text("Title") }, singleLine = true)
        OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), placeholder = { Text("Write something to save") })
        Button(onClick = { if (title.isNotBlank()) { scope.launch { vm.dao.addNote(Note(title = title.trim(), body = body)) }; title = ""; body = "" } }) { Text("Save") }
        LazyColumn { items(items, key = { it.id }) { n ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(n.title, fontWeight = FontWeight.Bold); Text(n.body) }
                    IconButton(onClick = { scope.launch { vm.dao.delNote(n) } }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        } }
    }
}

@Composable
fun SettingsScreen(vm: Vm, onBack: () -> Unit, nav: (Screen) -> Unit) {
    val p = vm.prefs
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var confirmWipe by remember { mutableStateOf(false) }
    var exportAll by remember { mutableStateOf(false) }
    val bgPick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.setBackground(it) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { val s = vm.export(exportAll); ctx.contentResolver.openOutputStream(uri)?.use { it.write(s.toByteArray()) } }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { vm.import(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText()) } }
    }
    Page("Settings", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Personality", fontWeight = FontWeight.Bold)
            listOf("Emotional (supportive)", "Concise (scientific)", "Friendly").forEachIndexed { i, n ->
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(p.personality.value == i, { p.personality.value = i }); Text(n) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Appearance", fontWeight = FontWeight.Bold)
            listOf("System", "Light", "Dark").forEachIndexed { i, n ->
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(p.dark.value == i, { p.dark.value = i }); Text("$n mode") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                seeds.forEachIndexed { i, (n, c) ->
                    Box(Modifier.size(42.dp).clip(CircleShape).background(c).border(if (p.theme.value == i) 3.dp else 0.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                        .clickable { p.theme.value = i })
                }
            }
            Row { Button(onClick = { bgPick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Gallery background") }
                Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { vm.setBackground(null) }) { Text("Remove") } }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SwitchRow("Online mode (free AI APIs)", p.online.value) { p.online.value = it }
            SwitchRow("Read answers aloud (online)", p.tts.value) { p.tts.value = it }
            SwitchRow("Background notifications", p.notif.value) { p.notif.value = it }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Cloud & data", fontWeight = FontWeight.Bold)
            Text("Pick Google Drive (or any cloud provider) in the file picker.", fontSize = 12.sp)
            Button(onClick = { exportAll = false; exporter.launch("darren-ai-chats.json") }) { Text("Save chats to cloud") }
            Button(onClick = { exportAll = true; exporter.launch("darren-ai-data.json") }) { Text("Save all my data to cloud") }
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json")) }) { Text("Restore from file") }
            OutlinedButton(onClick = { confirmWipe = true }) { Text("Delete all data") }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            TextButton(onClick = { nav(Screen.Terms) }) { Text("Terms & Conditions") }
            TextButton(onClick = { nav(Screen.About) }) { Text("About") }
        }
    }
    if (confirmWipe) AlertDialog(onDismissRequest = { confirmWipe = false }, title = { Text("Delete ALL chats, to-dos and notes?") },
        confirmButton = { TextButton(onClick = { vm.wipeAll(); confirmWipe = false }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } })
}

@Composable
fun SwitchRow(label: String, v: Boolean, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(v, set) }

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val photo = remember { ctx.assets.open("author.jpg").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
    Page("About", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(photo, "Darren Nyabadza", Modifier.size(180.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            Spacer(Modifier.height(10.dp))
            Text("Darren Ai", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Offline & online AI \u00b7 v1.0")
            Spacer(Modifier.height(10.dp))
            Text("Author: ${Author.NAME}", fontWeight = FontWeight.SemiBold)
            Text("Email: ${Author.EMAIL}")
            Text("Born: ${Author.DOB}")
            Spacer(Modifier.height(14.dp))
            Text(NOTICES.trim(), fontSize = 12.sp)
        }
    }
}
