package com.edgedeck.app.feature.intro

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.app.ui.theme.carbonFiber
import kotlinx.coroutines.launch

/** Full-screen "How to use EdgeDeck" guide. Monochrome; swipe or use Back / Next. */
@Composable
fun IntroScreen(onDone: () -> Unit) {
    val pages = IntroContent.pages
    val pager = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    BackHandler { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else onDone() }

    Box(Modifier.fillMaxSize().background(Carbon.Black).carbonFiber().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("How to use EdgeDeck", style = MaterialTheme.typography.labelLarge, color = Carbon.LightGray)
                TextButton(onClick = onDone) { Text("Skip", color = Carbon.LightGray) }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                val page = pages[index]
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Carbon.White)
                    Text(page.lead, style = MaterialTheme.typography.bodyLarge, color = Carbon.OffWhite)
                    page.points.forEach { point ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("—", style = MaterialTheme.typography.bodyMedium, color = Carbon.Gray)
                            Text(point, style = MaterialTheme.typography.bodyMedium, color = Carbon.LightGray)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { i ->
                    val selected = i == pager.currentPage
                    Box(
                        Modifier.padding(horizontal = 4.dp).size(8.dp)
                            .then(if (selected) Modifier.background(Carbon.White, CircleShape) else Modifier.border(1.dp, Carbon.Gray, CircleShape)),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                    enabled = pager.currentPage > 0,
                ) { Text("Back", color = if (pager.currentPage > 0) Carbon.LightGray else Carbon.Steel) }
                val last = pager.currentPage == pages.lastIndex
                OutlinedButton(onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                    Text(if (last) "Get started" else "Next", color = Carbon.White)
                }
            }
        }
    }
}
