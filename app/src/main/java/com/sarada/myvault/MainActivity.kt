package com.sarada.myvault

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sarada.myvault.data.VaultEntry
import com.sarada.myvault.data.VaultRepository
import com.sarada.myvault.security.PasswordGenerator
import com.sarada.myvault.security.VaultCrypto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.crypto.Cipher

private val Ink = Color(0xFF10151D)
private val Panel = Color(0xFF192330)
private val Panel2 = Color(0xFF202D3C)
private val Yellow = Color(0xFFFFD43B)
private val Teal = Color(0xFF65D6BA)
private val Muted = Color(0xFF9CAABA)
private val White = Color(0xFFF4F7FA)
private val Danger = Color(0xFFFF7777)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = android.graphics.Color.rgb(16, 21, 29)
        window.navigationBarColor = android.graphics.Color.rgb(16, 21, 29)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { VaultTheme { MyVaultApp() } }
    }
}


private fun startBiometricSetup(
    context: Context,
    repository: VaultRepository,
    snackbar: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope
) {
    val activity = context as? FragmentActivity ?: return
    if (BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
        scope.launch { snackbar.showSnackbar("A strong fingerprint or biometric lock is not available on this device.") }
        return
    }
    try {
        val cipher = repository.prepareBiometricSetupCipher()
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    try {
                        val authorized = result.cryptoObject?.cipher ?: error("Biometric authorization did not return a cipher.")
                        repository.finishBiometricSetup(authorized)
                        scope.launch { snackbar.showSnackbar("Fingerprint unlock enabled") }
                    } catch (error: Exception) {
                        scope.launch { snackbar.showSnackbar(error.message ?: "Could not enable fingerprint unlock") }
                    }
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    scope.launch { snackbar.showSnackbar(errString.toString()) }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Enable MY VAULT fingerprint unlock")
            .setSubtitle("Authenticate to protect the vault encryption key")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Cancel")
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    } catch (error: Exception) {
        scope.launch { snackbar.showSnackbar(error.message ?: "Fingerprint setup failed") }
    }
}

private fun startBiometricUnlock(
    context: Context,
    repository: VaultRepository,
    snackbar: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onUnlocked: () -> Unit
) {
    val activity = context as? FragmentActivity ?: return
    try {
        val cipher = repository.prepareBiometricUnlockCipher()
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authorized = result.cryptoObject?.cipher
                    if (authorized != null && repository.unlockWithBiometric(authorized)) {
                        onUnlocked()
                    } else {
                        scope.launch { snackbar.showSnackbar("Fingerprint unlock failed. Use your master password.") }
                    }
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    scope.launch { snackbar.showSnackbar(errString.toString()) }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock MY VAULT")
            .setSubtitle("Use your registered fingerprint")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("Cancel")
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    } catch (error: Exception) {
        scope.launch { snackbar.showSnackbar(error.message ?: "Fingerprint unlock unavailable. Use your master password.") }
    }
}

@Composable
private fun VaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Yellow, onPrimary = Ink, secondary = Teal,
            background = Ink, surface = Panel, surfaceVariant = Panel2,
            onBackground = White, onSurface = White, onSurfaceVariant = Muted,
            error = Danger
        ),
        content = content
    )
}

private data class CategorySpec(val name: String, val description: String, val icon: ImageVector)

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyVaultApp() {
    val context = LocalContext.current
    val repository = remember { VaultRepository(context) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var screen by remember { mutableStateOf(if (repository.hasVault()) "lock" else "setup") }
    var entries by remember { mutableStateOf(emptyList<VaultEntry>()) }
    var selected by remember { mutableStateOf<VaultEntry?>(null) }
    var editorCategory by remember { mutableStateOf<String?>(null) }
    var activeTab by remember { mutableStateOf("Home") }
    var query by remember { mutableStateOf("") }
    var master by remember { mutableStateOf("") }
    var restoreData by remember { mutableStateOf<ByteArray?>(null) }
    var setupRecovery by remember { mutableStateOf("") }
    var showRecovery by remember { mutableStateOf(false) }
    var recoveryAcknowledged by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var revealDetails by remember { mutableStateOf(false) }
    var backupOk by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf("No backup folder selected") }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, screen, showRecovery) {
        var pendingLock: Job? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (screen == "vault" && !showRecovery) {
                        pendingLock?.cancel()
                        pendingLock = scope.launch {
                            delay(60_000)
                            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                repository.lock()
                                entries = emptyList()
                                selected = null
                                editorCategory = null
                                screen = "lock"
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

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                repository.rememberBackupFolder(uri)
                backupOk = repository.backupToTree(uri)
                backupMessage = if (backupOk) "Encrypted backup verified" else "Backup failed. Check folder access."
                scope.launch { snackbar.showSnackbar(backupMessage) }
            } catch (e: Exception) {
                scope.launch { snackbar.showSnackbar(e.message ?: "Folder access failed") }
            }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                restoreData = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                require((restoreData?.size ?: 0) <= 25 * 1024 * 1024) { "Backup file is too large." }
                screen = "restore"
            } catch (e: Exception) {
                scope.launch { snackbar.showSnackbar(e.message ?: "Could not read backup") }
            }
        }
    }

    fun refresh() { entries = repository.entries() }
    fun backup() {
        backupOk = repository.backupToSavedFolder()
        backupMessage = if (backupOk) "Encrypted backup updated and verified" else "Vault saved locally. Choose a backup folder in Settings."
    }
    fun copyText(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipLabel = "MY VAULT " + label + " " + java.util.UUID.randomUUID()
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, value))
        scope.launch { snackbar.showSnackbar(label + " copied successfully") }
        scope.launch {
            delay(30_000)
            if (clipboard.primaryClipDescription?.label == clipLabel) clipboard.clearPrimaryClip()
        }
    }
    fun lock() {
        repository.lock()
        entries = emptyList()
        selected = null
        master = ""
        activeTab = "Home"
        screen = "lock"
    }

    Scaffold(
        containerColor = Ink,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = Panel2,
                    contentColor = White,
                    actionColor = Yellow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.padding(10.dp)
                )
            }
        },
        bottomBar = {
            if (screen == "vault" && selected == null && editorCategory == null) {
                NavigationBar(containerColor = Panel) {
                    listOf(
                        Triple("Home", Icons.Default.Home, "Home"),
                        Triple("Vault", Icons.Default.Shield, "Vault"),
                        Triple("Settings", Icons.Default.Settings, "Settings")
                    ).forEach { (label, icon, tab) ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Icon(icon, null) },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Yellow, selectedTextColor = Yellow,
                                indicatorColor = Panel2, unselectedIconColor = Muted, unselectedTextColor = Muted
                            )
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (screen == "vault" && selected == null && editorCategory == null && activeTab != "Settings") {
                ExtendedFloatingActionButton(
                    onClick = { editorCategory = "choose" },
                    containerColor = Yellow, contentColor = Ink,
                    icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add to Vault", fontWeight = FontWeight.Bold) }
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (screen) {
                "setup" -> SetupScreen(
                    onCreate = { password ->
                        try {
                            setupRecovery = VaultCrypto.newRecoveryPhrase()
                            repository.createVault(password, setupRecovery)
                            refresh()
                            showRecovery = true
                            recoveryAcknowledged = false
                            screen = "vault"
                            activeTab = "Home"
                        } catch (e: Exception) {
                            scope.launch { snackbar.showSnackbar(e.message ?: "Could not create vault") }
                        }
                    },
                    onRestore = { importPicker.launch(arrayOf("*/*")) }
                )
                "lock" -> LockScreen(
                    password = master,
                    onPassword = { master = it },
                    onUnlock = {
                        if (repository.unlock(master)) {
                            refresh()
                            master = ""
                            screen = "vault"
                            activeTab = "Home"
                            backup()
                        } else scope.launch { snackbar.showSnackbar("Incorrect password or damaged vault") }
                    },
                    onRestore = { importPicker.launch(arrayOf("*/*")) },
                    biometricEnabled = repository.biometricEnabled(),
                    onBiometricUnlock = {
                        startBiometricUnlock(context, repository, snackbar, scope) {
                            refresh()
                            screen = "vault"
                            activeTab = "Home"
                            backup()
                        }
                    }
                )
                "restore" -> RestoreScreen(
                    onRestore = { phrase, newPass, confirm ->
                        try {
                            require(newPass == confirm) { "The new master passwords do not match." }
                            repository.restoreBackup(restoreData ?: error("Choose a backup first."), phrase, newPass)
                            restoreData = null
                            refresh()
                            screen = "vault"
                            activeTab = "Home"
                            backup()
                            scope.launch { snackbar.showSnackbar("Vault restored successfully") }
                        } catch (e: Exception) {
                            scope.launch { snackbar.showSnackbar(e.message ?: "Restore failed") }
                        }
                    },
                    onCancel = {
                        restoreData = null
                        screen = if (repository.hasVault()) "lock" else "setup"
                    }
                )
                "vault" -> when {
                    selected != null && editorCategory == null -> EntryDetailsScreen(
                        entry = selected!!,
                        revealed = revealDetails,
                        onReveal = { revealDetails = !revealDetails },
                        onBack = { selected = null; revealDetails = false },
                        onCopy = ::copyText,
                        onEdit = { editorCategory = selected!!.category },
                        onDelete = { showDelete = true }
                    )
                    editorCategory != null -> EntryEditorDialog(
                        category = editorCategory!!,
                        initial = selected,
                        onDismiss = { editorCategory = null },
                        onSave = { entry ->
                            try {
                                repository.save(entry)
                                refresh()
                                backup()
                                editorCategory = null
                                selected = null
                                scope.launch { snackbar.showSnackbar("Changes saved") }
                            } catch (e: Exception) {
                                scope.launch { snackbar.showSnackbar(e.message ?: "Could not save item") }
                            }
                        }
                    )
                    activeTab == "Home" -> HomeScreen(entries, query, { query = it }, { selected = it }, { activeTab = "Vault" }, { editorCategory = "choose" })
                    activeTab == "Vault" -> VaultListScreen(entries, query, { query = it }, { selected = it })
                    else -> SettingsScreen(
                        backupMessage, backupOk,
                        onChooseFolder = { folderPicker.launch(null) },
                        onBackup = {
                            backup()
                            scope.launch { snackbar.showSnackbar(backupMessage) }
                        },
                        onImport = { importPicker.launch(arrayOf("*/*")) },
                        onLock = ::lock,
                        biometricEnabled = repository.biometricEnabled(),
                        onEnableBiometric = { startBiometricSetup(context, repository, snackbar, scope) },
                        onDisableBiometric = {
                            repository.disableBiometric()
                            scope.launch { snackbar.showSnackbar("Fingerprint unlock disabled") }
                        },
                        onChangePassword = { current, next ->
                            try {
                                repository.changeMasterPassword(current, next)
                                scope.launch { snackbar.showSnackbar("Master password changed") }
                            } catch (e: Exception) {
                                scope.launch { snackbar.showSnackbar(e.message ?: "Password change failed") }
                            }
                        }
                    )
                }
            }
        }
    }

    if (showRecovery) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = Panel,
            title = { Text("Save your recovery phrase", color = Yellow, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("This phrase unlocks your encrypted backup after reinstalling the app. It cannot be recovered if lost.", color = Muted)
                    Text(setupRecovery, color = White, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { copyText("recovery phrase", setupRecovery) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("Copy recovery phrase")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(recoveryAcknowledged, { recoveryAcknowledged = it })
                        Text("I saved this phrase somewhere safe.", color = White, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = recoveryAcknowledged, onClick = { showRecovery = false; setupRecovery = "" }) {
                    Text("Continue", color = Yellow)
                }
            }
        )
    }
    if (showDelete && selected != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            containerColor = Panel,
            title = { Text("Delete this item?") },
            text = { Text("This permanently removes the record from this vault.") },
            confirmButton = {
                TextButton(onClick = {
                    repository.delete(selected!!.id)
                    refresh()
                    backup()
                    selected = null
                    showDelete = false
                    scope.launch { snackbar.showSnackbar("Item deleted") }
                }) { Text("Delete", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel", color = Muted) } }
        )
    }
}

@Composable
private fun SetupScreen(onCreate: (String) -> Unit, onRestore: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Ink).padding(25.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KeyLogo(94)
        Spacer(Modifier.height(20.dp))
        Text("MY VAULT", color = White, fontSize = 29.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("Your personal digital safe", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(32.dp))
        Text("Create your master password", color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text("Choose a unique password with at least 10 characters.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))
        VaultPasswordField("Master password", password, { password = it }, reveal)
        Spacer(Modifier.height(10.dp))
        VaultPasswordField("Confirm master password", confirm, { confirm = it }, reveal)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(reveal, { reveal = it })
            Text("Show passwords", color = Muted, fontSize = 12.sp)
        }
        Button(
            onClick = { onCreate(password) },
            enabled = password.length >= 10 && password == confirm,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink),
            shape = RoundedCornerShape(15.dp)
        ) { Text("Create secure vault", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onRestore) { Text("Restore an existing backup", color = Teal) }
    }
}

@Composable
private fun LockScreen(
    password: String,
    onPassword: (String) -> Unit,
    onUnlock: () -> Unit,
    onRestore: () -> Unit,
    biometricEnabled: Boolean,
    onBiometricUnlock: () -> Unit
) {
    var reveal by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Ink).padding(26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KeyLogo(88)
        Spacer(Modifier.height(20.dp))
        Text("MY VAULT", color = White, fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("Vault locked", color = Muted)
        Spacer(Modifier.height(28.dp))
        VaultPasswordField("Master password", password, onPassword, reveal)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(reveal, { reveal = it })
            Text("Show password", color = Muted, fontSize = 12.sp)
        }
        Button(
            onClick = onUnlock, enabled = password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink)
        ) { Text("Unlock Vault", fontWeight = FontWeight.Bold) }
        if (biometricEnabled) {
            OutlinedButton(onClick = onBiometricUnlock, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Fingerprint, null)
                Spacer(Modifier.width(8.dp))
                Text("Unlock with fingerprint")
            }
        }
        TextButton(onClick = onRestore) { Text("Import encrypted backup", color = Teal) }
    }
}

@Composable
private fun RestoreScreen(onRestore: (String, String, String) -> Unit, onCancel: () -> Unit) {
    var phrase by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Ink).padding(22.dp), verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.Restore, null, tint = Yellow, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text("Restore your vault", color = White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Choose your .pvault file, enter its recovery phrase and set a new master password for this installation.", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(phrase, { phrase = it }, label = { Text("Backup recovery phrase") }, modifier = Modifier.fillMaxWidth(), minLines = 2, colors = fieldColors())
        Spacer(Modifier.height(9.dp))
        VaultPasswordField("New master password (10+ characters)", password, { password = it }, reveal)
        Spacer(Modifier.height(9.dp))
        VaultPasswordField("Confirm new master password", confirm, { confirm = it }, reveal)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(reveal, { reveal = it }); Text("Show passwords", color = Muted, fontSize = 12.sp)
        }
        Button(
            onClick = { onRestore(phrase.trim(), password, confirm) },
            enabled = phrase.length >= 16 && password.length >= 10 && password == confirm,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink)
        ) { Text("Decrypt & restore vault", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel", color = Muted) }
    }
}

@Composable
private fun HomeScreen(
    entries: List<VaultEntry>, query: String, onQuery: (String) -> Unit,
    onOpen: (VaultEntry) -> Unit, onVault: () -> Unit, onAdd: () -> Unit
) {
    val recent = entries.filter {
        it.title.contains(query, true) || it.category.contains(query, true) ||
            it.fields.values.any { value -> value.contains(query, true) }
    }.take(5)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MY VAULT", color = White, fontWeight = FontWeight.Black, fontSize = 21.sp, letterSpacing = 1.5.sp)
                Text("Everything important, securely kept.", color = Muted, fontSize = 12.sp)
            }
            KeyLogo(46)
        }
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Vault items", entries.size.toString(), Icons.Default.Shield, Modifier.weight(1f))
            StatCard("Categories", entries.map { it.category }.distinct().size.toString(), Icons.Default.GridView, Modifier.weight(1f))
        }
        Spacer(Modifier.height(17.dp))
        SearchBox(query, onQuery, "Search your vault")
        Spacer(Modifier.height(17.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recently added", color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onVault) { Text("View all", color = Teal) }
        }
        if (recent.isEmpty()) {
            EmptyState("Your vault is ready", "Add a bank account, card, website login or secure note.", Icons.Default.Lock)
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add your first item")
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                items(recent, key = { it.id }) { VaultEntryCard(it) { onOpen(it) } }
            }
        }
    }
}

@Composable
private fun VaultListScreen(entries: List<VaultEntry>, query: String, onQuery: (String) -> Unit, onOpen: (VaultEntry) -> Unit) {
    val filtered = entries.filter {
        it.title.contains(query, true) || it.category.contains(query, true) ||
            it.fields.values.any { value -> value.contains(query, true) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(22.dp))
        Text("My Vault", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(entries.size.toString() + " saved items", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(15.dp))
        SearchBox(query, onQuery, "Search by name or category")
        Spacer(Modifier.height(13.dp))
        if (filtered.isEmpty()) EmptyState("Nothing found", "Try another search or add a new item.", Icons.Default.Search)
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
            items(filtered, key = { it.id }) { VaultEntryCard(it) { onOpen(it) } }
        }
    }
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value = query, onValueChange = onQuery, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(hint, color = Muted) }, leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
        singleLine = true, shape = RoundedCornerShape(15.dp), colors = fieldColors()
    )
}

@Composable
private fun VaultEntryCard(entry: VaultEntry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Panel)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CategoryIcon(entry.category, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, color = White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.category, color = Muted, fontSize = 12.sp)
            val preview = entry.fields["username"] ?: entry.fields["email"] ?: entry.fields["accountNumber"]?.let(::maskAccount)
            if (!preview.isNullOrBlank()) Text(preview, color = Muted, fontSize = 11.sp, maxLines = 1)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun EntryDetailsScreen(
    entry: VaultEntry, revealed: Boolean, onReveal: () -> Unit, onBack: () -> Unit,
    onCopy: (String, String) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = White) }
            Text("Item details", color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, null, tint = Yellow) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, null, tint = Danger) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(entry.category, 54)
            Spacer(Modifier.width(13.dp))
            Column {
                Text(entry.title, color = White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(entry.category, color = Muted, fontSize = 12.sp)
            }
        }
        entry.fields["website"]?.takeIf { it.isNotBlank() }?.let { rawUrl ->
            val targetUrl = if (rawUrl.startsWith("https://") || rawUrl.startsWith("http://")) rawUrl else "https://" + rawUrl
            OutlinedButton(
                onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))) }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.OpenInBrowser, null)
                Spacer(Modifier.width(7.dp))
                Text("Open website")
            }
        }
        Spacer(Modifier.height(18.dp))
        if (entry.fields.isEmpty()) EmptyState("No details added", "Edit this item to add information.", Icons.Default.Description)
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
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
                    Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(15.dp)).padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(fieldLabel(key).uppercase(), color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
                        Spacer(Modifier.height(5.dp))
                        Text(shown, color = White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    if (sensitive || account) IconButton(onClick = onReveal) {
                        Icon(if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility, null, tint = Muted)
                    }
                    IconButton(onClick = { onCopy(fieldLabel(key), value) }) {
                        Icon(Icons.Default.ContentCopy, null, tint = Teal)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 14.dp)) {
            OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f), border = BorderStroke(1.dp, Yellow)) {
                Icon(Icons.Default.Edit, null); Spacer(Modifier.width(5.dp)); Text("Edit")
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f), border = BorderStroke(1.dp, Danger), colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)) {
                Icon(Icons.Default.DeleteOutline, null); Spacer(Modifier.width(5.dp)); Text("Delete")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditorDialog(category: String, initial: VaultEntry?, onDismiss: () -> Unit, onSave: (VaultEntry) -> Unit) {
    var chosenCategory by remember { mutableStateOf(if (category == "choose") null else category) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var fields by remember { mutableStateOf(initial?.fields ?: emptyMap()) }
    var showGenerator by remember { mutableStateOf(false) }
    var showSecret by remember { mutableStateOf(false) }
    var length by remember { mutableIntStateOf(12) }
    var generated by remember { mutableStateOf(PasswordGenerator.generate()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        containerColor = Panel,
        title = { Text(if (initial == null) "Add to Vault" else "Edit item", color = White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 590.dp)) {
                if (chosenCategory == null) {
                    Text("Choose what you want to save", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(11.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(categories) { item ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel2)
                                    .clickable { chosenCategory = item.name }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CategoryIcon(item.name, 42)
                                Spacer(Modifier.width(11.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, color = White, fontWeight = FontWeight.SemiBold)
                                    Text(item.description, color = Muted, fontSize = 11.sp)
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = Muted)
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryIcon(chosenCategory!!, 38)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chosenCategory!!, color = White, fontWeight = FontWeight.SemiBold)
                            Text("Only filled fields appear in details", color = Muted, fontSize = 10.sp)
                        }
                        if (initial == null) TextButton(onClick = { chosenCategory = null }) { Text("Change", color = Teal) }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        VaultInput("Title / display name", title, { title = it })
                        (fieldSets[chosenCategory] ?: emptyList()).forEach { key ->
                            Spacer(Modifier.height(8.dp))
                            if (key == "password") {
                                OutlinedTextField(
                                    value = fields[key].orEmpty(),
                                    onValueChange = { fields = fields + (key to it) },
                                    label = { Text("Password") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        Row {
                                            IconButton(onClick = { showSecret = !showSecret }) {
                                                Icon(if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                                            }
                                            IconButton(onClick = { showGenerator = true }) { Icon(Icons.Default.AutoAwesome, null, tint = Yellow) }
                                        }
                                    },
                                    colors = fieldColors()
                                )
                            } else {
                                VaultInput(
                                    fieldLabel(key), fields[key].orEmpty(),
                                    { fields = fields + (key to it) },
                                    secret = key == "cardPin" && !showSecret
                                )
                            }
                        }
                        if (chosenCategory == "Payment Card") {
                            Spacer(Modifier.height(7.dp))
                            Text("Card PIN is highly sensitive. Save it only if you accept the additional risk.", color = Yellow, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (chosenCategory != null) TextButton(
                enabled = title.isNotBlank(),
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
                }
            ) { Text("Save changes", color = Yellow, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )

    if (showGenerator) {
        AlertDialog(
            onDismissRequest = { showGenerator = false },
            containerColor = Panel2,
            title = { Text("Password Generator", color = White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text("Default pattern: special + uppercase + lowercase + number + random characters.", color = Muted, fontSize = 12.sp)
                    Text(generated, color = Teal, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Length: " + length, color = White)
                    Slider(length.toFloat(), { length = it.toInt() }, valueRange = 8f..32f, steps = 23)
                    OutlinedButton(onClick = { generated = PasswordGenerator.generate(length) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(7.dp)); Text("Generate again")
                    }
                    Button(
                        onClick = { fields = fields + ("password" to generated); showGenerator = false },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink)
                    ) { Text("Use this password") }
                }
            },
            confirmButton = { TextButton(onClick = { fields = fields + ("password" to generated); showGenerator = false }) { Text("Use password", color = Yellow) } },
            dismissButton = { TextButton(onClick = { showGenerator = false }) { Text("Cancel", color = Muted) } }
        )
    }
}

@Composable
private fun SettingsScreen(
    backupMessage: String, backupOk: Boolean,
    onChooseFolder: () -> Unit, onBackup: () -> Unit, onImport: () -> Unit,
    onLock: () -> Unit,
    biometricEnabled: Boolean,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onChangePassword: (String, String) -> Unit
) {
    var showChange by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(20.dp))
        Text("Settings", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Security, backup and app preferences", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(17.dp))
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).padding(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, null, tint = if (backupOk) Teal else Yellow, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Encrypted backup", color = White, fontWeight = FontWeight.Bold)
                    Text(backupMessage, color = Muted, fontSize = 11.sp)
                }
                Icon(if (backupOk) Icons.Default.CheckCircle else Icons.Default.Info, null, tint = if (backupOk) Teal else Yellow)
            }
            Spacer(Modifier.height(11.dp))
            Button(onClick = onChooseFolder, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Ink)) {
                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Choose backup folder")
            }
            OutlinedButton(onClick = onBackup, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Sync, null); Spacer(Modifier.width(8.dp)); Text("Update encrypted backup")
            }
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Restore, null); Spacer(Modifier.width(8.dp)); Text("Import / restore backup")
            }
            Text("A single encrypted .pvault file is updated after changes. Keep a separate copy of the backup and recovery phrase.", color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(13.dp))
        SettingsRow(
            Icons.Default.Fingerprint,
            if (biometricEnabled) "Disable fingerprint unlock" else "Enable fingerprint unlock",
            "Use Android biometric authentication to unlock"
        ) {
            if (biometricEnabled) onDisableBiometric() else onEnableBiometric()
        }
        SettingsRow(Icons.Default.Key, "Change master password", "Update the password used to unlock this vault") { showChange = true }
        SettingsRow(Icons.Default.Timer, "Automatic lock", "Locks the vault after 60 seconds in the background") {}
        SettingsRow(Icons.Default.Lock, "Lock vault now", "Clear the unlocked session") { onLock() }
        Spacer(Modifier.height(8.dp))
        Text("Privacy", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        SettingsRow(Icons.Default.WifiOff, "Offline by design", "No internet permission, account or cloud sync") {}
        SettingsRow(Icons.Default.PhonelinkLock, "Screen protection", "Screenshots and recent-app previews are blocked") {}
        SettingsRow(Icons.Default.ContentCopy, "Clipboard", "Copied data is cleared after 30 seconds if unchanged") {}
    }
    if (showChange) {
        AlertDialog(
            onDismissRequest = { showChange = false },
            containerColor = Panel,
            title = { Text("Change master password", color = White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VaultPasswordField("Current master password", current, { current = it }, reveal)
                    VaultPasswordField("New master password", next, { next = it }, reveal)
                    VaultPasswordField("Confirm new password", confirm, { confirm = it }, reveal)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(reveal, { reveal = it }); Text("Show passwords", color = Muted, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = current.isNotBlank() && next.length >= 10 && next == confirm,
                    onClick = { onChangePassword(current, next); showChange = false; current = ""; next = ""; confirm = "" }
                ) { Text("Update", color = Yellow) }
            },
            dismissButton = { TextButton(onClick = { showChange = false }) { Text("Cancel", color = Muted) } }
        )
    }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Teal, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, color = Muted, fontSize = 11.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun StatCard(title: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(modifier.background(Panel, RoundedCornerShape(17.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Teal, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(9.dp))
        Column {
            Text(value, color = White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(title, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String, icon: ImageVector) {
    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(62.dp).clip(CircleShape).background(Panel2), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Yellow, modifier = Modifier.size(29.dp))
        }
        Spacer(Modifier.height(11.dp))
        Text(title, color = White, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun KeyLogo(size: Int) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * .22f).dp)).background(Yellow), contentAlignment = Alignment.Center) {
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
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * .26f).dp)).background(Panel2), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Teal, modifier = Modifier.size((size * .52f).dp))
    }
}

@Composable
private fun VaultInput(label: String, value: String, onValue: (String) -> Unit, secret: Boolean = false) {
    OutlinedTextField(
        value = value, onValueChange = onValue, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), singleLine = label != "Notes",
        minLines = if (label == "Notes") 3 else 1,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        colors = fieldColors(), shape = RoundedCornerShape(13.dp)
    )
}

@Composable
private fun VaultPasswordField(label: String, value: String, onValue: (String) -> Unit, reveal: Boolean) {
    OutlinedTextField(
        value = value, onValueChange = onValue, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        colors = fieldColors(), shape = RoundedCornerShape(14.dp)
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Yellow, unfocusedBorderColor = Color(0xFF465363),
    focusedLabelColor = Yellow, unfocusedLabelColor = Muted,
    cursorColor = Yellow, focusedTextColor = White, unfocusedTextColor = White
)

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

private fun maskAccount(value: String): String = if (value.length <= 4) "••••" else "•••• •••• " + value.takeLast(4)
