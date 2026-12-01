package com.mwmods.wardio.ui.activities

import android.R.attr.icon
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwmods.wardio.BuildConfig
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.ui.theme.WardioTheme
import androidx.compose.ui.platform.LocalUriHandler

class AboutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsManager = SettingsManager.getInstance(this)
        enableEdgeToEdge()
        setContent {
            val themeMode = settingsManager.themeMode
            val systemInDarkTheme = isSystemInDarkTheme()
            val targetDarkTheme = when (themeMode) {
                1 -> false
                2 -> true
                else -> systemInDarkTheme
            }
            var useCustomColors by remember { mutableStateOf(settingsManager.useCustomColors) }
            var customColorPalette by remember { mutableIntStateOf(settingsManager.customColorPalette) }
            var useAmoledPitchBlack by remember { mutableStateOf(settingsManager.useAmoledPitchBlack) }

            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        useCustomColors = settingsManager.useCustomColors
                        customColorPalette = settingsManager.customColorPalette
                        useAmoledPitchBlack = settingsManager.useAmoledPitchBlack
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette,
                useAmoledPitchBlack = useAmoledPitchBlack
            ) {
                AboutScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { },
                actions = {
                    IconButton(onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = stringResource(R.string.cd_system_settings),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Logo Section
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(200.dp)
            ) {
                val infiniteTransition = rememberInfiniteTransition(label = "rotation")
                val rotation by infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 10000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "diamond_rotation"
                )

                Icon(
                    painter = painterResource(id = R.drawable.ic_logo_diamonds),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                    modifier = Modifier
                        .fillMaxSize()
                        .rotate(rotation)
                )
                Icon(
                    painter = painterResource(id = R.drawable.ic_logo_note),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(200.dp)
                )
            }

            // Version
            Text(
                text = "${stringResource(R.string.version)} ${BuildConfig.VERSION_NAME}",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(32.dp))

            // Buttons
            val uriHandler = LocalUriHandler.current

            Button(
                onClick = { 
                    uriHandler.openUri("https://wardio-player.pages.dev")
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = stringResource(R.string.web_version),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.web_version)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Diagnostic: playback stalls don't crash, so they never reach the crash report screen.
            // Logging is off by default; the switch turns it on only while chasing a problem.
            val aboutContext = LocalContext.current
            var logEnabled by remember { mutableStateOf(com.mwmods.wardio.tools.PlaybackLog.isEnabled(aboutContext)) }
            var showClearLogDialog by remember { mutableStateOf(false) }
            val noPlaybackLogText = stringResource(R.string.playback_log_none)
            val playbackLogDeletedText = stringResource(R.string.playback_log_deleted)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        val intent = com.mwmods.wardio.tools.PlaybackLog.shareIntent(aboutContext)
                        if (intent != null) aboutContext.startActivity(intent)
                        else android.widget.Toast.makeText(aboutContext, noPlaybackLogText, android.widget.Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Text(text = stringResource(R.string.playback_log_share))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = { showClearLogDialog = true },
                    modifier = Modifier.size(width = 48.dp, height = 40.dp),
                    contentPadding = PaddingValues(0.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.playback_log_delete),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = logEnabled,
                    onCheckedChange = {
                        logEnabled = it
                        com.mwmods.wardio.tools.PlaybackLog.setEnabled(aboutContext, it)
                    }
                )
            }

            if (showClearLogDialog) {
                AlertDialog(
                    onDismissRequest = { showClearLogDialog = false },
                    title = { Text(stringResource(R.string.playback_log_delete_title)) },
                    text = { Text(stringResource(R.string.playback_log_delete_message)) },
                    confirmButton = {
                        TextButton(onClick = {
                            showClearLogDialog = false
                            val deleted = com.mwmods.wardio.tools.PlaybackLog.clear(aboutContext)
                            android.widget.Toast.makeText(
                                aboutContext,
                                if (deleted) playbackLogDeletedText else noPlaybackLogText,
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearLogDialog = false }) { Text(stringResource(R.string.cancel)) }
                    }
                )
            }

            Spacer(modifier = Modifier.height(32.dp))

            // Developer Info — signature-style block matching the Wardio app's branding
            Column(modifier = Modifier.fillMaxWidth()) {
                val mwPurple = Color(0xFF7C3AED)
                val mwViolet = Color(0xFFA78BFA)
                val monogramBrush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFA78BFA),
                        Color(0xFF7C3AED),
                        Color(0xFFC4B5FD),
                        Color(0xFFF0ABFC)
                    )
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = mwPurple.copy(alpha = 0.07f),
                    border = BorderStroke(1.dp, mwPurple.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = stringResource(R.string.dev_owner_label).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = mwViolet,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.dev_owner_name_ar),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.dev_owner_name_en),
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Signature: gradient "MW" monogram with a tapering flourish, Wardio-style
                        Text(
                            text = stringResource(R.string.dev_signature_label).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = mwViolet,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            Text(
                                text = "MW",
                                style = TextStyle(
                                    brush = monogramBrush,
                                    fontSize = 40.sp,
                                    fontWeight = FontWeight.Black,
                                    fontStyle = FontStyle.Italic,
                                    letterSpacing = (-2).sp
                                )
                            )
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(bottom = 5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(44.dp)
                                        .height(2.dp)
                                        .background(mwPurple.copy(alpha = 0.9f), RoundedCornerShape(2.dp))
                                )
                                Box(
                                    modifier = Modifier
                                        .width(30.dp)
                                        .height(2.dp)
                                        .background(mwPurple.copy(alpha = 0.6f), RoundedCornerShape(2.dp))
                                )
                                Box(
                                    modifier = Modifier
                                        .width(16.dp)
                                        .height(2.dp)
                                        .background(mwPurple.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
                                )
                            }
                        }
                        HorizontalDivider(thickness = 1.dp, color = mwPurple.copy(alpha = 0.5f))
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.dev_signature_sub),
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = stringResource(R.string.dev_contact_label).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = mwViolet,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )
                        Text(
                            text = stringResource(R.string.dev_contact_value),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = mwPurple,
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            modifier = Modifier.clickable {
                                // wa.me/<username> expects the username without the leading '@'.
                                val username = context.getString(R.string.dev_contact_value)
                                    .trim().removePrefix("@")
                                val whatsappUri = Uri.parse("https://wa.me/${Uri.encode(username)}")
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, whatsappUri).apply {
                                        setPackage("com.whatsapp")
                                    }
                                    context.startActivity(intent)
                                } catch (e: android.content.ActivityNotFoundException) {
                                    // WhatsApp not installed: fall back to the wa.me web link,
                                    // which prompts the user to install it or opens WhatsApp Web.
                                    uriHandler.openUri(whatsappUri.toString())
                                }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Based on Lune (GPL-3.0): attribution to the upstream project
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Lune",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.based_on_lune),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable {
                        runCatching { uriHandler.openUri("https://github.com/MrDemonc/Lune") }
                    }
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Open Source Libraries
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.open_source_libraries),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.secondary濃(0.7f)
                )
                
                // Coil
                Text(
                    text = "Coil",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.coil_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))


                // Gson
                Text(
                    text = "Gson",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.gson_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Room
                Text(
                    text = "Room",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.room_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Jaudiotagger
                Text(
                    text = "Jaudiotagger",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.jaudiotagger_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Jetpack Compose",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.compose_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Quicksand Font
                Text(
                    text = "Quicksand Font",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.quicksand_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.height(32.dp))

        }
    }
}

@Composable
fun MaterialTheme.secondary濃(alpha: Float): Color {
    return colorScheme.secondary.copy(alpha = alpha)
}


