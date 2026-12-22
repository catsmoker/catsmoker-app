package com.catsmoker.app.application.startup

import com.catsmoker.app.BuildConfig

import com.catsmoker.app.R

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.ui.theme.NdotFontFamily
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** Shortest time the logo stays up before the dashboard takes over (two frames + one beat). */
private const val STARTUP_MIN_VISIBLE_MILLIS = 120L

@Composable
fun StartupScreen(onFinished: () -> Unit) {
    // Warm up the Ndot font in background to prevent Dashboard transition lag
    // Using a non-zero size to ensure measurement occurs
    Box(modifier = Modifier.size(1.dp).graphicsLayer { alpha = 0f }) {
        Text(text = "Warmup", fontFamily = NdotFontFamily)
    }

    LaunchedEffect(Unit) {
        // Two frames so the favicon and the dot row are actually on screen, plus a short beat:
        // the hand-off to the dashboard reads as a transition instead of a blank flash. A cold
        // start should reach an interactive dashboard immediately — the old 1200 ms "simulated
        // loading" was pure latency on top of the platform splash screen.
        withFrameNanos { }
        withFrameNanos { }
        delay(STARTUP_MIN_VISIBLE_MILLIS.milliseconds)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Theme background, not fixed black: the red logo and dots read on both.
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .displayCutoutPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(120.dp)
            )
            
            Spacer(modifier = Modifier.height(32.dp))
            
            DotMatrixLoading()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 48.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                fontFamily = NdotFontFamily,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
fun DotMatrixLoading() {
    val infiniteTransition = rememberInfiniteTransition(label = "loading")
    val dotCount = 3
    
    val activeDot by infiniteTransition.animateValue(
        initialValue = 0,
        targetValue = dotCount,
        typeConverter = Int.VectorConverter,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "activeDot"
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val dotColor = Color.Red
        repeat(dotCount) { index ->
            val alpha = if (index <= activeDot) 1f else 0.2f
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .background(dotColor)
            )
        }
    }
}
