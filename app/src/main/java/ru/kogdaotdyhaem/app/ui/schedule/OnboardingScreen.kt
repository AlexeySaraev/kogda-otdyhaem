package ru.kogdaotdyhaem.app.ui.schedule

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.kogdaotdyhaem.app.R

@Composable
fun OnboardingScreen(onCreate: () -> Unit, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = page > 0) { page-- }
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sc_app_name), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onSkip, modifier = Modifier.testTag("onboarding_skip")) { Text(stringResource(R.string.sc_skip)) }
        }
        Crossfade(targetState = page, animationSpec = tween(200), modifier = Modifier.weight(1f), label = "onboarding_page") { step ->
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                OnboardingArt(step)
                val title = when (step) {
                    0 -> R.string.sc_onboarding_1
                    1 -> R.string.sc_onboarding_2
                    else -> R.string.sc_onboarding_3
                }
                val desc = when (step) {
                    0 -> R.string.sc_onboarding_1_body
                    1 -> R.string.sc_onboarding_2_body
                    else -> R.string.sc_onboarding_3_body
                }
                Text(
                    text = stringResource(title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(desc), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val stepLabel = stringResource(R.string.sc_onboarding_page, page + 1, 3)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = stepLabel },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(3) { index ->
                Box(
                    Modifier.size(width = if (index == page) 22.dp else 8.dp, height = 8.dp)
                        .background(
                            color = if (index == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape,
                        )
                )
            }
        }
        Button(
            onClick = { if (page == 2) onCreate() else page++ },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("onboarding_next"),
        ) {
            Text(stringResource(if (page == 2) R.string.sc_create_schedule else R.string.sc_next))
        }
        if (page == 2) {
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sc_skip_create)) }
        } else if (page > 0) {
            TextButton(onClick = { page-- }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sc_back)) }
        }
    }
}

@Composable
private fun OnboardingArt(step: Int) {
    val artLabel = stringResource(
        when (step) {
            0 -> R.string.sc_intro_work
            1 -> R.string.sc_intro_together
            else -> R.string.sc_intro_income
        }
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(artLabel, style = MaterialTheme.typography.labelLarge)
            when (step) {
                0 -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ShiftTone.DAY, ShiftTone.DAY, ShiftTone.NIGHT, ShiftTone.OFF, ShiftTone.OFF).forEachIndexed { index, tone ->
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
                            ) {
                                Column(Modifier.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text((12 + index).toString(), fontWeight = FontWeight.SemiBold)
                                    ScColorDot(tone)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    repeat(2) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(7) { column ->
                                val shared = column in 3..4
                                Box(
                                    Modifier.weight(1f).height(18.dp).background(
                                        color = if (shared) MaterialTheme.colorScheme.primary else if ((column + row) % 2 == 0) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(5.dp),
                                    )
                                )
                            }
                        }
                    }
                }
                else -> {
                    Text("₽", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                        listOf(11, 18, 14, 25, 30, 26).forEach { height ->
                            Box(Modifier.weight(1f).height(height.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
    }
}

