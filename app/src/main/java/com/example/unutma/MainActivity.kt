package com.example.unutma

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color as AColor
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.unutma.data.Guide
import com.example.unutma.data.Prefs
import com.example.unutma.data.Repo
import com.example.unutma.data.Settings
import com.example.unutma.data.SortOrder
import com.example.unutma.data.ThemeMode
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.notify.CalendarWatch
import com.example.unutma.notify.Notifier
import com.example.unutma.ui.ArchiveScreen
import com.example.unutma.ui.CalendarScreen
import com.example.unutma.ui.EditorScreen
import com.example.unutma.ui.EditorTarget
import com.example.unutma.ui.HelpScreen
import com.example.unutma.ui.HomeScaffold
import com.example.unutma.ui.HomeTab
import com.example.unutma.ui.LabelsScreen
import com.example.unutma.ui.NotesScreen
import com.example.unutma.ui.RoutinesScreen
import com.example.unutma.ui.SettingsScreen
import com.example.unutma.ui.rememberRoutines
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.UnutmaTheme
import com.example.unutma.util.Lang
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_NOTE = "com.example.unutma.OPEN_NOTE"
        const val ACTION_NEW_NOTE = "com.example.unutma.NEW_NOTE"
        const val ACTION_NEW_LIST = "com.example.unutma.NEW_LIST"
        const val ACTION_VOICE = "com.example.unutma.VOICE"
        const val ACTION_NEW_PHOTO = "com.example.unutma.NEW_PHOTO"
        const val ACTION_OPEN_CALENDAR = "com.example.unutma.OPEN_CALENDAR"
        const val ACTION_NEW_EVENT = "com.example.unutma.NEW_EVENT"
        const val ACTION_OPEN_ROUTINES = "com.example.unutma.OPEN_ROUTINES"
    }

    /** The latest intent from a widget or notification, handled by the UI. */
    private val incoming = mutableStateOf<Intent?>(null)

    // Unlocking on Android 7–9 uses the lock screen's own confirm screen.
    private var onUnlocked: (() -> Unit)? = null
    private lateinit var credentialLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        credentialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK) onUnlocked?.invoke()
            onUnlocked = null
        }
        if (savedInstanceState == null) incoming.value = intent
        Repo.scope.launch {
            Guide.seedIfNeeded(applicationContext) // guide notes on first launch
            Repo.maintenance(applicationContext)
            CalendarWatch.schedule(applicationContext)
        }

        setContent {
            val settings by Prefs.get(this).state.collectAsState()
            val dark = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
                )
            }
            UnutmaTheme(darkTheme = dark, accentKey = settings.accentKey, textScale = settings.textSize.scale) {
                UnutmaApp(settings, incoming, ::unlock)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = intent
    }

    /** Fingerprint/face or the phone's PIN, pattern or password. */
    fun unlock(onSuccess: () -> Unit) {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isDeviceSecure) {
            Toast.makeText(this, Lang.str(R.string.set_a_screen_lock_on_your_phone_to_protect), Toast.LENGTH_LONG).show()
            onSuccess(); return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val prompt = BiometricPrompt.Builder(this)
                .setTitle(Lang.str(R.string.unlock_note))
                // Strong biometrics (or the screen lock) — weak face unlock can't open the encryption key.
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
            prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onSuccess() }
            })
        } else {
            @Suppress("DEPRECATION")
            val i = km.createConfirmDeviceCredentialIntent(Lang.str(R.string.unlock_note), null)
            if (i == null) { onSuccess(); return }
            onUnlocked = onSuccess
            credentialLauncher.launch(i)
        }
    }
}

/** The app's screens: the home tabs (Notes, Routines, Calendar) and whatever is opened on top. */
@Composable
fun UnutmaApp(settings: Settings, incoming: MutableState<Intent?>, unlock: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val vm: AppViewModel = viewModel()
    val notes by vm.notes.collectAsState()
    val rows by vm.rows.collectAsState()
    val archived by vm.archived.collectAsState()
    val labels by vm.labels.collectAsState()
    var newEventRequested by remember { mutableStateOf(false) }
    fun toast(text: String, long: Boolean = false) =
        Toast.makeText(ctx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    /** Locked notes ask for the fingerprint or screen lock first. */
    fun open(note: Note) {
        if (note.isLocked) unlock { vm.openEditor(EditorTarget(note.id)) } else vm.openEditor(EditorTarget(note.id))
    }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) vm.createFromSpeech(text)
    }
    fun talk() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, Lang.str(R.string.say_a_note_or_shopping_list_eggs_milk_and))
        try { speech.launch(i) } catch (_: ActivityNotFoundException) { toast(Lang.str(R.string.speech_recognition_isnt_available_on_this), long = true) }
    }

    fun feedback() {
        val i = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, Lang.str(R.string.unutma_feedback))
        }
        try { ctx.startActivity(i) } catch (_: ActivityNotFoundException) { toast(Lang.str(R.string.no_email_app_found)) }
    }

    // Widgets and notifications. Collected (not keyed on the intent) so clearing `incoming` can't cancel
    // the note lookup halfway — that used to leave you on the notes list instead of the note.
    LaunchedEffect(Unit) {
        snapshotFlow { incoming.value }.filterNotNull().collect { i ->
            incoming.value = null
            when (i.action) {
                MainActivity.ACTION_OPEN_NOTE -> {
                    val id = i.getIntExtra(Notifier.EXTRA_NOTE_ID, -1)
                    val n = if (id > 0) Repo.notes(ctx).get(id) else null
                    if (n != null && !n.isArchived) { vm.home(); open(n) }
                }
                MainActivity.ACTION_NEW_NOTE -> { vm.home(); vm.openEditor(EditorTarget(0, NOTE_TYPE_TEXT)) }
                MainActivity.ACTION_NEW_LIST -> { vm.home(); vm.openEditor(EditorTarget(0, NOTE_TYPE_LIST)) }
                MainActivity.ACTION_NEW_PHOTO -> { vm.home(); vm.openEditor(EditorTarget(0, NOTE_TYPE_TEXT, photo = true)) }
                MainActivity.ACTION_VOICE -> talk()
                MainActivity.ACTION_OPEN_CALENDAR -> { vm.home(); vm.showTab(HomeTab.CALENDAR) }
                MainActivity.ACTION_NEW_EVENT -> { vm.home(); vm.showTab(HomeTab.CALENDAR); newEventRequested = true }
                MainActivity.ACTION_OPEN_ROUTINES -> { vm.home(); vm.showTab(HomeTab.ROUTINES) }
            }
        }
    }
    // Back from Routines or Calendar goes to Notes first.
    BackHandler(enabled = vm.stack.size == 1 && vm.homeTab != HomeTab.NOTES) { vm.showTab(HomeTab.NOTES) }
    BackHandler(enabled = vm.stack.size > 1) { vm.pop() }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        when (val r = vm.stack.last()) {
            Route.Notes -> HomeScaffold(vm.homeTab, vm::showTab) {
                when (vm.homeTab) {
                    HomeTab.ROUTINES -> RoutinesScreen(rememberRoutines(notes, labels), onOpen = ::open, onTick = vm::toggleCheck)
                    HomeTab.CALENDAR -> CalendarScreen(
                        notes,
                        onOpenNote = { id -> notes.firstOrNull { it.id == id }?.let(::open) },
                        openNewEvent = newEventRequested,
                        onNewEventShown = { newEventRequested = false },
                    )
                    // Just your notes: events live in the Calendar tab, routines in the Routines tab.
                    HomeTab.NOTES -> NotesScreen(
                        rows = rows,
                        labels = labels,
                        sortOrder = settings.sortOrder,
                        onOpen = ::open,
                        onNew = { type, labelId -> vm.openEditor(EditorTarget(0, type, labelId)) },
                        onVoice = ::talk,
                        onArchive = { vm.push(Route.Archive) },
                        onDeleted = { vm.push(Route.Deleted) },
                        onReorderLabels = vm::reorderLabels,
                        onSortCustom = {
                            Prefs.get(ctx).update { it.copy(sortOrder = SortOrder.CUSTOM) }
                            toast(Lang.str(R.string.sorted_by_your_order_now_change_it_in))
                        },
                        onLabels = { vm.push(Route.Labels(create = labels.isEmpty())) },
                        onSettings = { vm.push(Route.Settings) },
                        onFeedback = ::feedback,
                        onSetLabel = vm::setLabel,
                        onTogglePinTop = vm::togglePinTop,
                        onToggleLock = { ids ->
                            val chosen = notes.filter { it.id in ids }
                            if (chosen.isNotEmpty() && chosen.all { it.isLocked }) {
                                // Unlocking needs the fingerprint / screen lock first (it also lets the notes be decrypted).
                                unlock { vm.unlock(ids) { ok -> if (!ok) toast(Lang.str(R.string.some_notes_couldnt_be_unlocked_try_again), long = true) } }
                            } else vm.lock(ids)
                        },
                        onArchiveNotes = vm::archive,
                        onDeleteNotes = vm::delete,
                        onCreateLabelFor = vm::createLabelFor,
                    )
                }
            }
            is Route.Edit -> EditorScreen(
                target = r.target,
                labels = labels,
                allNotes = notes,
                onBack = vm::pop,
                onOpenLink = { title ->
                    val found = notes.firstOrNull { noteDisplayTitle(it).equals(title, ignoreCase = true) }
                    if (found != null) open(found) else vm.openEditor(EditorTarget(0, NOTE_TYPE_TEXT, title = title))
                },
                onManageLabels = { vm.push(Route.Labels()) },
                unlock = unlock,
            )
            Route.Settings -> SettingsScreen(settings, { change -> Prefs.get(ctx).update(change) }, vm::pop, ::feedback, onHelp = { vm.push(Route.Help) }, unlock = unlock)
            Route.Help -> HelpScreen(vm::pop)
            Route.Archive, Route.Deleted -> ArchiveScreen(
                // Archive = put away on purpose (kept); Recently deleted = deleted (removed after a while).
                notes = archived.filter { (it.deletedAt != null) == (r == Route.Deleted) },
                labels = labels,
                archiveDays = settings.archiveDays,
                deletedView = r == Route.Deleted,
                onBack = vm::pop,
                onRestore = { n -> vm.restore(n.id) },
                onDelete = vm::delete,
                onDeleteForever = vm::deleteForever,
            )
            is Route.Labels -> LabelsScreen(
                startCreating = r.create,
                labels = labels,
                counts = notes.groupingBy { it.labelId ?: -1 }.eachCount(),
                onBack = vm::pop,
                onAdd = vm::addLabel,
                onUpdate = vm::updateLabel,
                onDelete = vm::deleteLabel,
                onReorder = vm::reorderLabels,
            )
        }
    }
}
