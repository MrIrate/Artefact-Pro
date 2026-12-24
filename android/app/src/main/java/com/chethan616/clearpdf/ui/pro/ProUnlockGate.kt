package com.chethan616.clearpdf.ui.pro

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val GATE_PREFS = "artefact_pro_unlock_gate"
private const val KEY_UNLOCKED = "unlocked_v1"
private const val KEY_YT_DONE = "yt_done_v1"
private const val KEY_X_DONE = "x_done_v1"

private const val YOUTUBE_URL = "https://www.youtube.com/@kamlesshmaurya"
private const val X_URL = "https://x.com/kamlesshmaurya"

@Composable
fun ProUnlockGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(GATE_PREFS, Context.MODE_PRIVATE)
    }
    var unlocked by remember { mutableStateOf(prefs.getBoolean(KEY_UNLOCKED, false)) }
    if (unlocked) {
        content()
        return
    }

    var ytDone by remember { mutableStateOf(prefs.getBoolean(KEY_YT_DONE, false)) }
    var xDone by remember { mutableStateOf(prefs.getBoolean(KEY_X_DONE, false)) }
    var note by remember { mutableStateOf<String?>(null) }

    val canUnlock = ytDone && xDone

    fun openExternal(url: String, prefKey: String, onMarked: () -> Unit) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (opened) {
            prefs.edit().putBoolean(prefKey, true).apply()
            onMarked()
            note = null
        } else {
            note = "Could not open browser. Visit: $url"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0F172A), Color(0xFF1E1B4B), Color(0xFF090D16)),
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF151C2F))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "ARTEFACT PRO",
                color = Color(0xFF38BDF8),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Text(
                text = "100% Offline Document Suite",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "PDF • DOCX • XLSX • RTF • HTML • ZIP • Offline QR\n\nApp ko unlock karne ke liye dono channels par Subscribe & Follow karein (@kamlesshmaurya):",
                color = Color(0xFFCBD5E1),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = { openExternal(YOUTUBE_URL, KEY_YT_DONE) { ytDone = true } },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (ytDone) Color(0xFF15803D) else Color(0xFFDC2626),
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = if (ytDone) "✓ 1. YouTube Opened (@kamlesshmaurya)" else "▶ 1. Subscribe on YouTube (@kamlesshmaurya)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
            }

            Button(
                onClick = { openExternal(X_URL, KEY_X_DONE) { xDone = true } },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (xDone) Color(0xFF15803D) else Color(0xFF111827),
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = if (xDone) "✓ 2. X Opened (@kamlesshmaurya)" else "𝕏 2. Follow on X (@kamlesshmaurya)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
            }

            Spacer(Modifier.height(6.dp))

            if (canUnlock) {
                Button(
                    onClick = {
                        prefs.edit().putBoolean(KEY_UNLOCKED, true).apply()
                        unlocked = true
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF38BDF8),
                        contentColor = Color(0xFF0B1120),
                    ),
                ) {
                    Text(
                        text = "🔓 Unlock Artefact Pro",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                    )
                }
            } else {
                OutlinedButton(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        text = "🔒 Complete Step 1 & Step 2 to Unlock",
                        color = Color(0xFF94A3B8),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
            }

            note?.let {
                Text(
                    text = it,
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }

            Text(
                text = "Zero Internet Permission • Runs 100% Offline on Device",
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
