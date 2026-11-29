package com.mwmods.wardio.ui.activities

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.CrashHandler

/**
 * A minimal, dependency-light screen shown right after the app recovers from a crash. It
 * intentionally avoids the app's normal theme/settings machinery so it keeps working even if
 * the crash was caused by something in that layer.
 */
class CrashReportActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val report = CrashHandler.getLastCrashReport(this) ?: getString(R.string.crash_no_details)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CrashReportScreen(
                    report = report,
                    onCopy = { copyToClipboard(report) },
                    onShare = { shareReport(report) },
                    onRestart = { restartApp() }
                )
            }
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Wardio Crash Report", text))
        Toast.makeText(this, getString(R.string.crash_report_copied), Toast.LENGTH_SHORT).show()
    }

    private fun shareReport(text: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.crash_share_chooser)))
    }

    private fun restartApp() {
        CrashHandler.clearLastCrashReport(this)
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        finish()
    }
}

@Composable
private fun CrashReportScreen(
    report: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRestart: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF1A1A1A)) {
        Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            Text(
                text = stringResource(R.string.crash_title),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.crash_hint),
                fontSize = 14.sp,
                color = Color(0xFFBBBBBB)
            )
            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                color = Color(0xFF0D0D0D),
                shape = MaterialTheme.shapes.medium
            ) {
                SelectionContainer {
                    Text(
                        text = report,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        color = Color(0xFF7FFF7F),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.crash_copy))
                }
                OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.crash_share))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = onRestart,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C3AED))
            ) {
                Text(stringResource(R.string.crash_restart))
            }
        }
    }
}
