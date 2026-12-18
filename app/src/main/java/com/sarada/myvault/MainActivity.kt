package com.sarada.myvault

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sarada.myvault.data.VaultEntry
import com.sarada.myvault.data.VaultRepository
import com.sarada.myvault.security.PasswordGenerator
import com.sarada.myvault.security.PasswordOptions
import com.sarada.myvault.security.VaultCrypto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

private val AccentYellow = Color(0xFFFFD43B)
private val AccentTeal = Color(0xFF62CDB0)
private val DangerRed = Color(0xFFE45F67)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { MyVaultApp() }
    }
}

private data class CategorySpec(val name: String, val description: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val categories = listOf(
    CategorySpec("Bank Account", "Bank accounts and online banking", Icons.Default.AccountBalance),
    CategorySpec("Payment Card", "Debit and credit card details", Icons.Default.CreditCard),
    CategorySpec("Website / App Login", "Websites and application accounts", Icons.Default.Language),
    CategorySpec("Email Account", "Email addresses and passwords", Icons.Default.Email),
    CategorySpec("Wi-Fi Network", "Wireless network details", Icons.Default.Wifi),
    CategorySpec("Secure Notes", "Private information and notes", Icons.Default.Description)
)

private val fieldSets = mapOf(
    "Bank Account" to listOf("accountName", "accountNumber", "accountType", "branch", "username", "email", "password", "website", "notes"),
    "Payment Card" to listOf("bank", "cardholder", "cardType", "cardNumber", "expiry", "cardPin", "associatedAccount", "notes"),
    "Website / App Login" to listOf("website", "username", "email", "password", "notes"),
    "Email Account" to listOf("email", "username", "password", "recoveryEmail", "notes"),
    "Wi-Fi Network" to listOf("networkName", "password", "routerUrl", "notes"),
    "Secure Notes" to listOf("notes")
)

@Composable
private fun MyVaultTheme(dark: Boolean, content: @Composable () -> Unit) {
    val scheme = if (dark) {
        darkColorScheme(
            primary = AccentYellow,
            onPrimary = Color(0xFF101010),
            secondary = AccentTeal,
            background = Color.Black,
            surface = Color(0xFF101010),
            surfaceVariant = Color(0xFF1D1D1D),
            onBackground = Color(0xFFF5F5F5),
            onSurface = Color(0xFFF5F5F5),
            onSurfaceVariant = Color(0xFFAAAAAA),
            error = DangerRed
        )
    } else {
        lightColorScheme(
            primary = AccentYellow,
            onPrimary = Color(0xFF101010),
            secondary = Color(0xFF14745D),
            background = Color(0xFFF5F5F5),
            surface = Color.White,
            surfaceVariant = Color(0xFFEAEAEA),
            onBackground = Color(0xFF161616),
            onSurface = Color(0xFF161616),
            onSurfaceVariant = Color(0xFF666666),
            error = DangerRed
        )
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyVaultApp() {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val repository = remember { VaultRepository(context) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var themeMode by remember { mutableStateOf(repository.themeMode()) }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (themeMode) {
        "oled" -> true
        "light" -> false
        else -> systemDark
    }

    var screen by remember {
        mutableStateOf(
            when {
                repository.hasPinVault() -> "lock"
                repository.hasLegacyVault() -> "legacyRecovery"
                else -> "setup"
            }
        )
    }
    var entries by remember { mutableStateOf(emptyList<VaultEntry>()) }
    var selected by remember { mutableStateOf<VaultEntry?>(null) }
    var editorCategory by remember { mutableStateOf<String?>(null) }
    var activeTab by remember { mutableStateOf("Home") }
    var query by remember { mutableStateOf("") }
    var restoreData by remember { mutableStateOf<ByteArray?>(null) }
    var backupFileName by remember { mutableStateOf("") }
    var recoveryPhrase by remember { mutableStateOf("") }
    var showRecovery by remember { mutableStateOf(false) }
    var recoveryAcknowledged by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf("No backup folder selected") }
    var backupOk by remember { mutableStateOf(false) }
    var revealDetails by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var lockoutRefresh by remember { mutableIntStateOf(0) }

    SideEffect {
        activity?.window?.let { window ->
            val barColor = if (dark) android.graphics.Color.BLACK else android.graphics.Color.rgb(245, 245, 245)
            window.statusBarColor = barColor
            window.navigationBarColor = barColor
            WindowCompat.setDecorFitsSystemWindows(window, true)
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !dark
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = !dark
        }
    }

    fun refreshEntries() {
        entries = repository.entries()
    }

    fun updateBackupStatus() {
        backupOk = repository.backupToSavedFolder()
        backupMessage = if (backupOk) {
            "Encrypted backup updated and verified"
        } else {
            "Saved on this device · no backup folder selected"
        }
    }

    fun copyText(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipLabel = "MY VAULT " + label + " " + java.util.UUID.randomUUID()
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, value))
        scope.launch { snackbar.showSnackbar(label + " copied") }
        val seconds = repository.clipboardClearSeconds()
        if (seconds > 0) {
            scope.launch {
                delay(seconds * 1000L)
                if (clipboard.primaryClipDescription?.label == clipLabel) {
                    clipboard.clearPrimaryClip()
                }
            }
        }
    }

    fun lockVault() {
        repository.lock()
        entries = emptyList()
        selected = null
        editorCategory = null
        revealDetails = false
        activeTab = "Home"
        screen = "lock"
    }

    fun handleUnlock(pin: String) {
        val remaining = repository.pinLockoutRemainingMillis()
        if (remaining > 0) {
            scope.launch { snackbar.showSnackbar("Try again in " + ((remaining + 999) / 1000) + " seconds.") }
            return
        }
        if (repository.unlock(pin)) {
            refreshEntries()
            screen = "vault"
            activeTab = "Home"
            updateBackupStatus()
        } else {
            val lockout = repository.recordPinFailure()
            lockoutRefresh++
            scope.launch {
                snackbar.showSnackbar(
                    if (lockout > 0) "Too many incorrect PIN attempts. Try again in " + (lockout / 1000) + " seconds."
                    else "Incorrect PIN"
                )
            }
        }
    }

    fun createNewVault(pin: String) {
        try {
            val phrase = VaultCrypto.newRecoveryPhrase()
            repository.createVault(pin, phrase)
            recoveryPhrase = phrase
            recoveryAcknowledged = false
            refreshEntries()
            screen = "vault"
            activeTab = "Home"
            showRecovery = true
            updateBackupStatus()
        } catch (error: Exception) {
            scope.launch { snackbar.showSnackbar(error.message ?: "Could not create vault") }
        }
    }

    fun restoreFromBackup(phrase: String, newPin: String, confirmPin: String) {
        try {
            require(newPin == confirmPin) { "The new PINs do not match." }
            val bytes = restoreData ?: error("Choose your encrypted .pvault backup first.")
            repository.restoreBackup(bytes, phrase.trim(), newPin)
            restoreData?.fill(0)
            restoreData = null
            backupFileName = ""
            refreshEntries()
            screen = "vault"
            activeTab = "Home"
            updateBackupStatus()
            scope.launch { snackbar.showSnackbar("Backup verified · new PIN saved") }
        } catch (error: Exception) {
            scope.launch { snackbar.showSnackbar(error.message ?: "Could not restore backup") }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                repository.rememberBackupFolder(uri)
                backupOk = repository.backupToTree(uri)
                backupMessage = if (backupOk) "Encrypted backup verified" else "Backup failed · check folder access"
                scope.launch { snackbar.showSnackbar(backupMessage) }
            } catch (error: Exception) {
                scope.launch { snackbar.showSnackbar(error.message ?: "Folder access failed") }
            }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 25 * 1024 * 1024) { "Backup file is too large." }
                        output.write(buffer, 0, count)
                    }
                    buffer.fill(0)
                    output.toByteArray()
                } ?: error("Could not open the selected file.")
                require(bytes.size >= 64) { "The selected file is too small to be a valid backup." }
                restoreData?.fill(0)
                restoreData = bytes
                backupFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected backup"
                screen = "restore"
            } catch (error: Exception) {
                scope.launch { snackbar.showSnackbar(error.message ?: "Could not read backup file") }
            }
        }
    }

    DisposableEffect(lifecycleOwner, screen, showRecovery) {
        var pendingLock: Job? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (screen == "vault" && !showRecovery) {
                        pendingLock?.cancel()
                        val seconds = repository.autoLockSeconds()
                        if (seconds == 0) {
                            lockVault()
                        } else if (seconds > 0) {
                            pendingLock = scope.launch {
                                delay(seconds * 1000L)
                                if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                    lockVault()
                                }
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_START -> pendingLock?.cancel()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pendingLock?.cancel()
        }
    }

    MyVaultTheme(dark = dark) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = {
                SnackbarHost(snackbar) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            },
            bottomBar = {
                if (screen == "vault" && selected == null && editorCategory == null) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        listOf(
                            Triple("Home", Icons.Default.Home, "Home"),
                            Triple("Vault", Icons.Default.Shield, "Vault")
                        ).forEach { (label, icon, tab) ->
                            NavigationBarItem(
                                selected = activeTab == tab,
                                onClick = { activeTab = tab },
                                icon = { Icon(icon, null) },
                                label = { Text(label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (screen == "vault" && selected == null && editorCategory == null) {
                    ExtendedFloatingActionButton(
                        onClick = { editorCategory = "choose" },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        icon = { Icon(Icons.Default.Add, null) },
                        text = { Text("Add to Vault", fontWeight = FontWeight.Bold) }
                    )
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (screen) {
                    "setup" -> SetupPinScreen(
                        onCreate = ::createNewVault,
                        onRestore = { screen = "restore" },
                        onChooseRestoreFile = { importPicker.launch(arrayOf("*/*")) }
                    )
                    "lock" -> PinLockScreen(
                        lockoutRemaining = repository.pinLockoutRemainingMillis(),
                        lockoutRefresh = lockoutRefresh,
                        onUnlock = ::handleUnlock,
                        onForgotPin = { screen = "restore" },
                        onRestoreFile = { importPicker.launch(arrayOf("*/*")) }
                    )
                    "restore", "legacyRecovery" -> RestoreScreen(
                        selectedFileName = backupFileName,
                        legacyMode = screen == "legacyRecovery",
                        hasSelectedFile = restoreData != null,
                        onChooseFile = { importPicker.launch(arrayOf("*/*")) },
                        onRestore = ::restoreFromBackup,
                        onCancel = {
                            restoreData?.fill(0)
                            restoreData = null
                            backupFileName = ""
                            screen = when {
                                repository.hasPinVault() -> "lock"
                                repository.hasLegacyVault() -> "legacyRecovery"
                                else -> "setup"
                            }
                        }
                    )
                    "vault" -> {
                        when {
                            selected != null && editorCategory == null -> EntryDetailsScreen(
                                entry = selected!!,
                                revealed = revealDetails,
                                onReveal = { revealDetails = !revealDetails },
                                onBack = { selected = null; revealDetails = false },
                                onCopy = ::copyText,
                                onEdit = { editorCategory = selected!!.category },
                                onDelete = { deleteTarget = selected }
                            )
                            editorCategory != null -> {
                                EntryEditorDialog(
                                    category = editorCategory!!,
                                    initial = selected,
                                    onDismiss = { editorCategory = null },
                                    onSave = { entry ->
                                        try {
                                            repository.save(entry)
                                            refreshEntries()
                                            updateBackupStatus()
                                            editorCategory = null
                                            selected = null
                                            scope.launch { snackbar.showSnackbar("Changes saved") }
                                        } catch (error: Exception) {
                                            scope.launch { snackbar.showSnackbar(error.message ?: "Could not save item") }
                                        }
                                    }
                                )
                                MainVaultContent(
                                    activeTab = activeTab,
                                    entries = entries,
                                    query = query,
                                    onQuery = { query = it },
                                    onOpen = { selected = it },
                                    onOpenSettings = { settingsOpen = true },
                                    onOpenVault = { activeTab = "Vault" }
                                )
                            }
                            else -> MainVaultContent(
                                activeTab = activeTab,
                                entries = entries,
                                query = query,
                                onQuery = { query = it },
                                onOpen = { selected = it },
                                onOpenSettings = { settingsOpen = true },
                                onOpenVault = { activeTab = "Vault" }
                            )
                        }
                    }
                }
            }
        }

        SettingsOverlay(
            visible = settingsOpen && screen == "vault",
            onClose = { settingsOpen = false },
            repository = repository,
            themeMode = themeMode,
            onThemeChange = {
                repository.setThemeMode(it)
                themeMode = it
            },
            backupMessage = backupMessage,
            backupOk = backupOk,
            onBackup = {
                updateBackupStatus()
                scope.launch { snackbar.showSnackbar(backupMessage) }
            },
            onChooseBackupFolder = { folderPicker.launch(null) },
            onRestore = {
                settingsOpen = false
                screen = "restore"
            },
            onChangePin = { current, next ->
                repository.changePin(current, next)
                scope.launch { snackbar.showSnackbar("PIN changed successfully") }
            },
            onLock = {
                settingsOpen = false
                lockVault()
            }
        )

        if (showRecovery) {
            RecoveryPhraseDialog(
                phrase = recoveryPhrase,
                acknowledged = recoveryAcknowledged,
                onAcknowledged = { recoveryAcknowledged = it },
                onCopy = { copyText("recovery phrase", recoveryPhrase) },
                onContinue = {
                    showRecovery = false
                    recoveryPhrase = ""
                }
            )
        }

        if (deleteTarget != null) {
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text("Delete this item?") },
                text = { Text("This permanently removes the record from this vault.") },
                confirmButton = {
                    TextButton(onClick = {
                        val target = deleteTarget
                        try {
                            if (target != null) repository.delete(target.id)
                            refreshEntries()
                            updateBackupStatus()
                            selected = null
                            deleteTarget = null
                            scope.launch { snackbar.showSnackbar("Item deleted") }
                        } catch (error: Exception) {
                            scope.launch { snackbar.showSnackbar(error.message ?: "Could not delete item") }
                        }
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun SetupPinScreen(
    onCreate: (String) -> Unit,
    onRestore: () -> Unit,
    onChooseRestoreFile: () -> Unit
) {
    var firstPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var step by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    val currentPin = if (step == 0) firstPin else confirmPin

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KeyLogo(82)
        Spacer(Modifier.height(18.dp))
        Text("MY VAULT", fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("Your private space", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(30.dp))
        Text(if (step == 0) "Create a 4-digit PIN" else "Confirm your PIN", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            if (step == 0) "This PIN unlocks your vault on this device."
            else "Enter the same four digits again.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(18.dp))
        PinKeypad(
            pin = currentPin,
            onPinChange = { value ->
                error = ""
                if (step == 0) firstPin = value else confirmPin = value
            },
            onConfirm = {
                if (step == 0) {
                    if (firstPin.length == 4) step = 1
                } else if (confirmPin == firstPin) {
                    onCreate(firstPin)
                } else {
                    confirmPin = ""
                    error = "PINs do not match. Try again."
                }
            },
            confirmEnabled = currentPin.length == 4,
            error = error,
            confirmLabel = if (step == 0) "Continue" else "Create Vault"
        )
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onRestore) { Text("Restore an encrypted backup") }
        TextButton(onClick = onChooseRestoreFile) { Text("Choose .pvault file") }
    }
}

@Composable
private fun PinLockScreen(
    lockoutRemaining: Long,
    lockoutRefresh: Int,
    onUnlock: (String) -> Unit,
    onForgotPin: () -> Unit,
    onRestoreFile: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var remaining by remember { mutableLongStateOf(lockoutRemaining) }

    LaunchedEffect(lockoutRefresh, lockoutRemaining) {
        remaining = lockoutRemaining
        while (remaining > 0) {
            delay(1000)
            remaining = (remaining - 1000).coerceAtLeast(0)
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KeyLogo(82)
        Spacer(Modifier.height(18.dp))
        Text("MY VAULT", fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("Welcome back", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        Text("Enter your PIN", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        PinKeypad(
            pin = pin,
            onPinChange = {
                pin = it
                error = ""
            },
            onConfirm = {
                if (pin.length == 4 && remaining <= 0) {
                    onUnlock(pin)
                    pin = ""
                    error = ""
                }
            },
            confirmEnabled = pin.length == 4 && remaining <= 0,
            error = if (remaining > 0) "Try again in " + ((remaining + 999) / 1000) + " seconds." else error,
            confirmLabel = if (remaining > 0) "Locked" else "Unlock"
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onForgotPin) { Text("Forgot PIN? Recover from backup") }
        TextButton(onClick = onRestoreFile) { Text("Choose encrypted .pvault file") }
    }
}

@Composable
private fun PinKeypad(
    pin: String,
    onPinChange: (String) -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean,
    error: String,
    confirmLabel: String
) {
    val view = LocalView.current
    Column(
        Modifier.fillMaxWidth().widthIn(max = 330.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            repeat(4) { index ->
                val filled = index < pin.length
                val scale by animateFloatAsState(if (filled) 1.12f else 1f, animationSpec = tween(150), label = "pin-dot")
                Box(
                    Modifier.size(15.dp).graphicsLayer(scaleX = scale, scaleY = scale)
                        .clip(CircleShape)
                        .background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "⌫")
        keys.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { key ->
                    PinKeyButton(
                        label = key,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            when (key) {
                                "C" -> onPinChange("")
                                "⌫" -> onPinChange(pin.dropLast(1))
                                else -> if (pin.length < 4) onPinChange(pin + key)
                            }
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Icon(Icons.Default.LockOpen, null)
            Spacer(Modifier.width(8.dp))
            Text(confirmLabel, fontWeight = FontWeight.Bold)
        }
        AnimatedVisibility(visible = error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun PinKeyButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, animationSpec = tween(90), label = "pin-key")
    Box(
        modifier.height(57.dp).padding(vertical = 4.dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .clip(RoundedCornerShape(17.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = if (label.length == 1 && label[0].isDigit()) 23.sp else 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun RestoreScreen(
    selectedFileName: String,
    legacyMode: Boolean,
    hasSelectedFile: Boolean,
    onChooseFile: () -> Unit,
    onRestore: (String, String, String) -> Unit,
    onCancel: () -> Unit
) {
    var phrase by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var revealPhrase by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Restore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(12.dp))
        Text(if (legacyMode) "Recover your existing vault" else "Forgot your PIN?", fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text(
            if (legacyMode) {
                "This version uses PIN-only unlock. Import the encrypted backup you made before updating. Your previous local vault files are kept until recovery succeeds."
            } else {
                "Select your encrypted .pvault backup and enter the recovery phrase saved when the vault was created."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(18.dp))
        OutlinedButton(onClick = onChooseFile, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.FolderOpen, null)
            Spacer(Modifier.width(8.dp))
            Text(if (hasSelectedFile) "Choose a different backup" else "Select encrypted backup")
        }
        if (hasSelectedFile) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.InsertDriveFile, null, tint = AccentTeal)
                Spacer(Modifier.width(9.dp))
                Text(selectedFileName, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.CheckCircle, null, tint = AccentTeal)
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = phrase,
            onValueChange = { phrase = it.filterNot(Char::isWhitespace) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Backup recovery phrase") },
            minLines = 2,
            visualTransformation = if (revealPhrase) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { revealPhrase = !revealPhrase }) {
                    Icon(if (revealPhrase) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        PinTextField("New 4-digit PIN", newPin) { newPin = it }
        Spacer(Modifier.height(10.dp))
        PinTextField("Confirm new PIN", confirmPin) { confirmPin = it }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { onRestore(phrase, newPin, confirmPin) },
            enabled = hasSelectedFile && phrase.length >= 16 && newPin.length == 4 && confirmPin.length == 4,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(15.dp)
        ) {
            Icon(Icons.Default.VerifiedUser, null)
            Spacer(Modifier.width(8.dp))
            Text("Verify backup & set PIN", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Cancel")
        }
    }
}

@Composable
private fun PinTextField(label: String, value: String, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { next -> if (next.length <= 4 && next.all(Char::isDigit)) onValue(next) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
    )
}

@Composable
private fun RecoveryPhraseDialog(
    phrase: String,
    acknowledged: Boolean,
    onAcknowledged: (Boolean) -> Unit,
    onCopy: () -> Unit,
    onContinue: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Save your recovery phrase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This phrase is needed to restore your vault from a .pvault backup if you forget your PIN. Keep it somewhere separate and private.")
                Text(phrase, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                OutlinedButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ContentCopy, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Copy recovery phrase")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(acknowledged, onAcknowledged)
                    Text("I saved this phrase somewhere safe.", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = acknowledged, onClick = onContinue) { Text("Continue") }
        }
    )
}

@Composable
private fun MainVaultContent(
    activeTab: String,
    entries: List<VaultEntry>,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (VaultEntry) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenVault: () -> Unit
) {
    AnimatedContent(
        targetState = activeTab,
        transitionSpec = {
            (fadeIn(tween(180)) + slideInHorizontally(tween(180)) { it / 18 }) togetherWith
                (fadeOut(tween(120)) + slideOutHorizontally(tween(120)) { -it / 18 })
        },
        label = "vault-tabs"
    ) { target ->
        if (target == "Home") {
            HomeScreen(entries, query, onQuery, onOpen, onOpenSettings, onOpenVault)
        } else {
            VaultListScreen(entries, query, onQuery, onOpen, onOpenSettings)
        }
    }
}

@Composable
private fun HomeScreen(
    entries: List<VaultEntry>,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (VaultEntry) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenVault: () -> Unit
) {
    val recent = entries.filter { matchesEntry(it, query) }.take(5)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MY VAULT", fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
                Text("Your details, neatly secured.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Saved items", entries.size.toString(), Icons.Default.Shield, Modifier.weight(1f))
            StatCard("Categories", entries.map { it.category }.distinct().size.toString(), Icons.Default.GridView, Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        SearchBox(query, onQuery, "Search names, usernames or categories")
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recently added", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenVault) { Text("View all") }
        }
        if (recent.isEmpty()) {
            EmptyState(
                title = if (entries.isEmpty()) "Your vault is ready" else "Nothing found",
                subtitle = if (entries.isEmpty()) "Add a login, bank account, card or secure note." else "Try another search or add a new item.",
                icon = Icons.Default.Lock
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                items(recent, key = { it.id }) { entry -> VaultEntryCard(entry) { onOpen(entry) } }
            }
        }
    }
}

@Composable
private fun VaultListScreen(
    entries: List<VaultEntry>,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (VaultEntry) -> Unit,
    onOpenSettings: () -> Unit
) {
    val filtered = entries.filter { matchesEntry(it, query) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("My Vault", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(entries.size.toString() + " saved items", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Settings") }
        }
        Spacer(Modifier.height(14.dp))
        SearchBox(query, onQuery, "Search by title or category")
        Spacer(Modifier.height(12.dp))
        if (filtered.isEmpty()) {
            EmptyState("Nothing here yet", "Add a new item or try another search.", Icons.Default.Search)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                items(filtered, key = { it.id }) { entry -> VaultEntryCard(entry) { onOpen(entry) } }
            }
        }
    }
}

private fun matchesEntry(entry: VaultEntry, query: String): Boolean {
    if (query.isBlank()) return true
    val searchable = listOfNotNull(
        entry.title,
        entry.category,
        entry.fields["username"],
        entry.fields["email"],
        entry.fields["website"],
        entry.fields["networkName"],
        entry.fields["bank"]
    ).joinToString(" ")
    return searchable.contains(query, ignoreCase = true)
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        singleLine = true,
        shape = RoundedCornerShape(15.dp)
    )
}

@Composable
private fun VaultEntryCard(entry: VaultEntry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CategoryIcon(entry.category, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.category, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            val preview = entry.fields["username"] ?: entry.fields["email"]
            if (!preview.isNullOrBlank()) {
                Text(preview, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
            }
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EntryDetailsScreen(
    entry: VaultEntry,
    revealed: Boolean,
    onReveal: () -> Unit,
    onBack: () -> Unit,
    onCopy: (String, String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
            Text("Item details", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.primary) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(entry.category, 52)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(entry.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(entry.category, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        if (entry.fields.isEmpty()) {
            EmptyState("No details added", "Edit this item to add information.", Icons.Default.Description)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 14.dp)) {
                items(entry.fields.toList(), key = { it.first }) { pair ->
                    val key = pair.first
                    val value = pair.second
                    val sensitive = key in setOf("password", "cardPin", "recoveryCode", "secret")
                    val account = key == "accountNumber" || key == "cardNumber"
                    val shown = when {
                        sensitive && !revealed -> "••••••••••••"
                        account && !revealed -> maskAccount(value)
                        else -> value
                    }
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(fieldLabel(key).uppercase(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, letterSpacing = 1.sp)
                            Spacer(Modifier.height(5.dp))
                            Text(shown, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        if (sensitive || account) {
                            IconButton(onClick = onReveal) {
                                Icon(if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                            }
                        }
                        IconButton(onClick = { onCopy(fieldLabel(key), value) }) {
                            Icon(Icons.Default.ContentCopy, null, tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 12.dp)) {
            OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Edit, null)
                Spacer(Modifier.width(6.dp))
                Text("Edit")
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Icon(Icons.Default.DeleteOutline, null)
                Spacer(Modifier.width(6.dp))
                Text("Delete")
            }
        }
    }
}

@Composable
private fun EntryEditorDialog(
    category: String,
    initial: VaultEntry?,
    onDismiss: () -> Unit,
    onSave: (VaultEntry) -> Unit
) {
    var chosenCategory by remember { mutableStateOf(if (category == "choose") null else category) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var fields by remember { mutableStateOf(initial?.fields ?: emptyMap()) }
    var showSecret by remember { mutableStateOf(false) }
    var showGenerator by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(max = 690.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (initial == null) "Add to Vault" else "Edit item", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, null) }
                }
                if (chosenCategory == null) {
                    Text("Choose what you want to save", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(categories) { item ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { chosenCategory = item.name }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CategoryIcon(item.name, 42)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, fontWeight = FontWeight.SemiBold)
                                    Text(item.description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                }
                                Icon(Icons.Default.ChevronRight, null)
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryIcon(chosenCategory!!, 38)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chosenCategory!!, fontWeight = FontWeight.SemiBold)
                            Text("Only filled fields are saved", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                        }
                        if (initial == null) TextButton(onClick = { chosenCategory = null }) { Text("Change") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        VaultInput("Title / display name", title, { title = it })
                        (fieldSets[chosenCategory] ?: emptyList()).forEach { key ->
                            Spacer(Modifier.height(8.dp))
                            if (key == "password") {
                                OutlinedTextField(
                                    value = fields[key].orEmpty(),
                                    onValueChange = { fields = fields + (key to it) },
                                    label = { Text("Password") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        Row {
                                            IconButton(onClick = { showSecret = !showSecret }) {
                                                Icon(if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                                            }
                                            IconButton(onClick = { showGenerator = true }) {
                                                Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                )
                            } else {
                                VaultInput(fieldLabel(key), fields[key].orEmpty(), { fields = fields + (key to it) }, secret = key == "cardPin" && !showSecret)
                            }
                        }
                        if (chosenCategory == "Payment Card") {
                            Spacer(Modifier.height(8.dp))
                            Text("Card PINs are highly sensitive. Avoid saving them unless necessary.", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                        Button(
                            onClick = {
                                val cat = chosenCategory!!
                                onSave(
                                    VaultEntry(
                                        id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                                        category = cat,
                                        title = title.trim(),
                                        fields = fields.filterValues { it.isNotBlank() },
                                        createdAt = initial?.createdAt ?: System.currentTimeMillis(),
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                            },
                            enabled = title.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Save") }
                    }
                }
            }
        }
    }

    if (showGenerator) {
        PasswordGeneratorDialog(
            onDismiss = { showGenerator = false },
            onUse = { password ->
                fields = fields + ("password" to password)
                showSecret = true
                showGenerator = false
            }
        )
    }
}

@Composable
private fun PasswordGeneratorDialog(onDismiss: () -> Unit, onUse: (String) -> Unit) {
    var upper by remember { mutableIntStateOf(2) }
    var lower by remember { mutableIntStateOf(8) }
    var numbers by remember { mutableIntStateOf(4) }
    var symbolsCount by remember { mutableIntStateOf(2) }
    var symbolSet by remember { mutableStateOf(setOf('@', '#', '$', '%', '&', '*', '!', '?', '_', '+', '-', '=')) }
    var excludeAmbiguous by remember { mutableStateOf(true) }
    var generated by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val symbols = "@#$%&*!?_+-="
    val total = upper + lower + numbers + symbolsCount

    fun makePassword() {
        try {
            generated = PasswordGenerator.generate(
                PasswordOptions(
                    uppercaseCount = upper,
                    lowercaseCount = lower,
                    numberCount = numbers,
                    symbolCount = symbolsCount,
                    symbols = symbols.filter { it in symbolSet }.toSet().joinToString(""),
                    excludeAmbiguous = excludeAmbiguous
                )
            )
            error = ""
        } catch (problem: Exception) {
            error = problem.message ?: "Could not generate password."
        }
    }

    LaunchedEffect(upper, lower, numbers, symbolsCount, symbolSet, excludeAmbiguous) { makePassword() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(max = 720.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(18.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Password Generator", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, null) }
                }
                Text("Set the exact number of each character type.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Password length", modifier = Modifier.weight(1f))
                    Text(total.toString() + " characters", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                CountSelector("Uppercase (A–Z)", upper, { if (upper > 0) upper-- }, { if (total < 64) upper++ })
                CountSelector("Lowercase (a–z)", lower, { if (lower > 0) lower-- }, { if (total < 64) lower++ })
                CountSelector("Numbers (0–9)", numbers, { if (numbers > 0) numbers-- }, { if (total < 64) numbers++ })
                CountSelector("Symbols", symbolsCount, { if (symbolsCount > 0) symbolsCount-- }, { if (total < 64) symbolsCount++ })
                Text("Allowed symbols", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    symbols.chunked(4).forEach { group ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            group.forEach { symbol ->
                                FilterChip(
                                    selected = symbol in symbolSet,
                                    onClick = {
                                        symbolSet = if (symbol in symbolSet) symbolSet - symbol else symbolSet + symbol
                                    },
                                    label = { Text(symbol.toString()) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(excludeAmbiguous, { excludeAmbiguous = it })
                    Column {
                        Text("Avoid confusing characters", fontSize = 12.sp)
                        Text("0, O, 1, l and I", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Generated password", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { if (generated.isNotBlank()) makePassword() }) {
                                Icon(Icons.Default.Refresh, "Generate again")
                            }
                        }
                        Text(generated.ifBlank { "Adjust character counts to generate" }, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                total < 12 -> "Short password"
                                total < 16 -> "Good length"
                                else -> "Strong length"
                            },
                            color = MaterialTheme.colorScheme.secondary,
                            fontSize = 11.sp
                        )
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedButton(onClick = ::makePassword, modifier = Modifier.weight(1f), enabled = total in 4..64 && (symbolsCount == 0 || symbolSet.isNotEmpty())) {
                        Icon(Icons.Default.Refresh, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Generate")
                    }
                    Button(
                        onClick = { onUse(generated) },
                        modifier = Modifier.weight(1f),
                        enabled = generated.isNotBlank()
                    ) {
                        Icon(Icons.Default.Check, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Use password")
                    }
                }
            }
        }
    }
}

@Composable
private fun CountSelector(label: String, value: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), fontSize = 13.sp)
        IconButton(onClick = onMinus, enabled = value > 0) { Icon(Icons.Default.RemoveCircleOutline, null) }
        Text(value.toString().padStart(2, '0'), fontWeight = FontWeight.Bold, modifier = Modifier.width(25.dp))
        IconButton(onClick = onPlus, enabled = value < 64) { Icon(Icons.Default.AddCircleOutline, null) }
    }
}

@Composable
private fun SettingsOverlay(
    visible: Boolean,
    onClose: () -> Unit,
    repository: VaultRepository,
    themeMode: String,
    onThemeChange: (String) -> Unit,
    backupMessage: String,
    backupOk: Boolean,
    onBackup: () -> Unit,
    onChooseBackupFolder: () -> Unit,
    onRestore: () -> Unit,
    onChangePin: (String, String) -> Unit,
    onLock: () -> Unit
) {
    var page by remember { mutableStateOf("main") }
    var showChangePin by remember { mutableStateOf(false) }
    var autoLock by remember { mutableIntStateOf(repository.autoLockSeconds()) }
    var clipboardSeconds by remember { mutableIntStateOf(repository.clipboardClearSeconds()) }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(170)),
        exit = fadeOut(tween(130))
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = scaleIn(initialScale = 0.91f, animationSpec = tween(230)) + fadeIn(tween(230)),
                exit = scaleOut(targetScale = 0.96f, animationSpec = tween(130)) + fadeOut(tween(130)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .heightIn(max = 700.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 20.dp
                ) {
                    Column(Modifier.padding(18.dp).animateContentSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (page != "main") {
                                IconButton(onClick = { page = "main" }) { Icon(Icons.Default.ArrowBack, null) }
                            } else {
                                Icon(Icons.Default.Settings, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(9.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(if (page == "main") "Settings" else settingsTitle(page), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("MY VAULT", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, letterSpacing = 1.sp)
                            }
                            IconButton(onClick = onClose) { Icon(Icons.Default.Close, null) }
                        }
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = {
                                (fadeIn(tween(150)) + slideInHorizontally(tween(180)) { it / 12 }) togetherWith
                                    (fadeOut(tween(100)) + slideOutHorizontally(tween(140)) { -it / 12 })
                            },
                            label = "settings-page"
                        ) { target ->
                            Column(
                                Modifier.fillMaxWidth().heightIn(max = 570.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                when (target) {
                                    "main" -> {
                                        SettingsCategoryRow(Icons.Default.Shield, "Security", "PIN, auto-lock and device protection") { page = "security" }
                                        SettingsCategoryRow(Icons.Default.Palette, "Appearance", "System, OLED dark or light theme") { page = "appearance" }
                                        SettingsCategoryRow(Icons.Default.FolderOpen, "Backup & Restore", "Manage encrypted .pvault backups") { page = "backup" }
                                        SettingsCategoryRow(Icons.Default.VisibilityOff, "Privacy", "Clipboard and screen protection") { page = "privacy" }
                                        SettingsCategoryRow(Icons.Default.Info, "About", "Version and app details") { page = "about" }
                                        Spacer(Modifier.height(8.dp))
                                        OutlinedButton(onClick = onLock, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.Lock, null)
                                            Spacer(Modifier.width(7.dp))
                                            Text("Lock vault now")
                                        }
                                    }
                                    "security" -> {
                                        Text("App access", fontWeight = FontWeight.SemiBold)
                                        SettingsInfoRow(Icons.Default.Lock, "Four-digit PIN", "The only sign-in method. Password and fingerprint login are not used.")
                                        OutlinedButton(onClick = { showChangePin = true }, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.Key, null)
                                            Spacer(Modifier.width(7.dp))
                                            Text("Change PIN")
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text("Automatic lock", fontWeight = FontWeight.SemiBold)
                                        Text("Choose when the vault locks after you leave the app.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        listOf(0 to "Immediately", 30 to "30 seconds", 60 to "1 minute", 300 to "5 minutes", -1 to "Never").forEach { (seconds, label) ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                                                autoLock = seconds
                                                repository.setAutoLockSeconds(seconds)
                                            }.padding(vertical = 4.dp)) {
                                                RadioButton(selected = autoLock == seconds, onClick = {
                                                    autoLock = seconds
                                                    repository.setAutoLockSeconds(seconds)
                                                })
                                                Text(label, fontSize = 13.sp)
                                            }
                                        }
                                        SettingsInfoRow(Icons.Default.Shield, "PIN recovery", "Use your encrypted .pvault backup and recovery phrase if you forget your PIN.")
                                    }
                                    "appearance" -> {
                                        Text("Theme", fontWeight = FontWeight.SemiBold)
                                        listOf("system" to "Follow phone", "oled" to "OLED black", "light" to "Light").forEach { (mode, label) ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onThemeChange(mode) }.padding(vertical = 5.dp)) {
                                                RadioButton(selected = themeMode == mode, onClick = { onThemeChange(mode) })
                                                Text(label, fontSize = 13.sp)
                                            }
                                        }
                                        Text("The theme changes instantly and is saved on this device.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    "backup" -> {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(if (backupOk) Icons.Default.CheckCircle else Icons.Default.Info, null, tint = if (backupOk) AccentTeal else MaterialTheme.colorScheme.primary)
                                            Spacer(Modifier.width(9.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text("Encrypted backup", fontWeight = FontWeight.SemiBold)
                                                Text(backupMessage, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                            }
                                        }
                                        Button(onClick = onChooseBackupFolder, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.FolderOpen, null)
                                            Spacer(Modifier.width(7.dp))
                                            Text("Choose backup folder")
                                        }
                                        OutlinedButton(onClick = onBackup, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.Sync, null)
                                            Spacer(Modifier.width(7.dp))
                                            Text("Update backup now")
                                        }
                                        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.Restore, null)
                                            Spacer(Modifier.width(7.dp))
                                            Text("Restore / change forgotten PIN")
                                        }
                                        SettingsInfoRow(Icons.Default.Lock, ".pvault format", "The original encrypted backup format is preserved.")
                                    }
                                    "privacy" -> {
                                        Text("Clipboard clearing", fontWeight = FontWeight.SemiBold)
                                        Text("Copied values are automatically cleared if the clipboard has not changed.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        listOf(15 to "15 seconds", 30 to "30 seconds", 60 to "1 minute", 0 to "Do not clear automatically").forEach { (seconds, label) ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                                                clipboardSeconds = seconds
                                                repository.setClipboardClearSeconds(seconds)
                                            }.padding(vertical = 4.dp)) {
                                                RadioButton(selected = clipboardSeconds == seconds, onClick = {
                                                    clipboardSeconds = seconds
                                                    repository.setClipboardClearSeconds(seconds)
                                                })
                                                Text(label, fontSize = 13.sp)
                                            }
                                        }
                                        SettingsInfoRow(Icons.Default.Smartphone, "Screen protection", "Screenshots and recent-app previews are blocked.")
                                        SettingsInfoRow(Icons.Default.WifiOff, "Offline by design", "No network permission, cloud account or analytics.")
                                    }
                                    "about" -> {
                                        SettingsInfoRow(Icons.Default.Shield, "MY VAULT", "Version 2.0.0")
                                        SettingsInfoRow(Icons.Default.PhoneAndroid, "Local-first", "Your vault is stored encrypted on this device.")
                                        SettingsInfoRow(Icons.Default.Lock, "Encryption", "AES-256-GCM local storage and Argon2id encrypted backups.")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showChangePin) {
        ChangePinDialog(
            onDismiss = { showChangePin = false },
            onChange = { current, next ->
                onChangePin(current, next)
                showChangePin = false
            }
        )
    }
}

private fun settingsTitle(page: String): String = when (page) {
    "security" -> "Security"
    "appearance" -> "Appearance"
    "backup" -> "Backup & Restore"
    "privacy" -> "Privacy"
    else -> "About"
}

@Composable
private fun SettingsCategoryRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ChangePinDialog(onDismiss: () -> Unit, onChange: (String, String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PinTextField("Current PIN", current) { current = it; error = "" }
                PinTextField("New 4-digit PIN", next) { next = it; error = "" }
                PinTextField("Confirm new PIN", confirm) { confirm = it; error = "" }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(
                enabled = current.length == 4 && next.length == 4 && next == confirm && next != current,
                onClick = {
                    try {
                        onChange(current, next)
                    } catch (problem: Exception) {
                        error = problem.message ?: "Could not change PIN."
                    }
                }
            ) { Text("Update PIN") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun StatCard(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Row(modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(17.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(25.dp))
        Spacer(Modifier.width(9.dp))
        Column {
            Text(value, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(62.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(29.dp))
        }
        Spacer(Modifier.height(11.dp))
        Text(title, fontWeight = FontWeight.Bold)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun KeyLogo(size: Int) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * .22f).dp))
            .background(AccentYellow),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.Key, "MY VAULT", tint = Color(0xFF101010), modifier = Modifier.size((size * .62f).dp))
    }
}

@Composable
private fun CategoryIcon(category: String, size: Int) {
    val icon = when (category) {
        "Bank Account" -> Icons.Default.AccountBalance
        "Payment Card" -> Icons.Default.CreditCard
        "Website / App Login" -> Icons.Default.Language
        "Email Account" -> Icons.Default.Email
        "Wi-Fi Network" -> Icons.Default.Wifi
        else -> Icons.Default.Description
    }
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * .26f).dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size((size * .52f).dp))
    }
}

@Composable
private fun VaultInput(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    secret: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = label != "Notes",
        minLines = if (label == "Notes") 3 else 1,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    )
}

private fun fieldLabel(key: String): String = when (key) {
    "accountName" -> "Account holder name"
    "accountNumber" -> "Account number"
    "accountType" -> "Account type"
    "branch" -> "Branch"
    "username" -> "Username"
    "email" -> "Email address"
    "password" -> "Password"
    "website" -> "Website / Login URL"
    "notes" -> "Notes"
    "bank" -> "Bank name"
    "cardholder" -> "Cardholder name"
    "cardType" -> "Card type"
    "cardNumber" -> "Card number"
    "expiry" -> "Expiry date"
    "cardPin" -> "Card PIN"
    "associatedAccount" -> "Associated account"
    "recoveryEmail" -> "Recovery email"
    "networkName" -> "Wi-Fi network name"
    "routerUrl" -> "Router URL"
    else -> key.replaceFirstChar { it.uppercase() }
}

private fun maskAccount(value: String): String =
    if (value.length <= 4) "••••" else "•••• •••• " + value.takeLast(4)
