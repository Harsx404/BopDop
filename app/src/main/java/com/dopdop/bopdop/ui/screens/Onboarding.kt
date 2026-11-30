package com.dopdop.bopdop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dopdop.bopdop.R
import com.dopdop.bopdop.data.LibraryStore
import com.dopdop.bopdop.data.ThemeMode
import com.dopdop.bopdop.ui.LocalApp
import com.dopdop.bopdop.ui.Routes
import com.dopdop.bopdop.ui.components.bounceClick
import com.dopdop.bopdop.ui.theme.Bop
import com.dopdop.bopdop.ui.theme.BopType
import kotlinx.coroutines.launch

/**
 * First run, four pages, all skippable: hello; the languages your Home should lean to; connecting
 * YouTube Music and Spotify (optional); light, dark or AMOLED. Shown once; never to people who
 * already used the app before it existed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Onboarding() {
    val app = LocalApp.current
    val s = LibraryStore.state.collectAsState().value.settings
    val pager = rememberPagerState { 4 }
    val scope = rememberCoroutineScope()
    fun done() = LibraryStore.updateSettings { it.copy(onboarded = true) }
    fun next() = scope.launch { if (pager.currentPage < 3) pager.animateScrollToPage(pager.currentPage + 1) else done() }

    Box(Modifier.fillMaxSize().background(Bop.Pearl)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                // Page dots.
                repeat(4) { i ->
                    val c by animateColorAsState(if (i == pager.currentPage) Bop.Ink else Bop.Ink.copy(alpha = 0.2f), label = "dot")
                    Box(Modifier.padding(end = 6.dp).size(if (i == pager.currentPage) 22.dp else 8.dp, 8.dp).clip(RoundedCornerShape(50)).background(c))
                }
                Spacer(Modifier.weight(1f))
                Text("Skip", style = BopType.BodyStrong, color = Bop.Text2, modifier = Modifier.clip(RoundedCornerShape(50)).bounceClick { done() }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f)) { page ->
                Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center) {
                    when (page) {
                        0 -> {
                            Box(Modifier.size(132.dp).clip(RoundedCornerShape(32.dp)), contentAlignment = Alignment.Center) {
                                Image(painterResource(R.drawable.ic_launcher_bg), null, Modifier.fillMaxSize())
                                Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.height(28.dp))
                            Text("Welcome to Laya", style = BopType.Hero, color = Bop.Text)
                            Spacer(Modifier.height(10.dp))
                            Text("Every song, in rhythm. YouTube Music's whole catalogue, lossless when it can be, lyrics that follow the singer, and friends who listen with you.",
                                style = BopType.Headline, color = Bop.Text2)
                        }
                        1 -> {
                            Text("What do you listen to?", style = BopType.Display, color = Bop.Text)
                            Spacer(Modifier.height(8.dp))
                            Text("Home leans to these languages. Change them any time in Settings.", style = BopType.Body, color = Bop.Text2)
                            Spacer(Modifier.height(20.dp))
                            val chosen = s.languages.split(",").filter { it.isNotBlank() }.toSet()
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ONBOARD_LANGS.forEach { l ->
                                    val on = l in chosen
                                    Text(l.replaceFirstChar { it.uppercase() }, style = BopType.BodyStrong, color = if (on) Bop.OnInk else Bop.Text,
                                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Bop.Ink else Bop.Veil.copy(alpha = 0.6f))
                                            .bounceClick {
                                                val nextSet = if (on) chosen - l else chosen + l
                                                if (nextSet.isNotEmpty()) LibraryStore.updateSettings { st -> st.copy(languages = ONBOARD_LANGS.filter { it in nextSet }.joinToString(",")) }
                                            }.padding(horizontal = 16.dp, vertical = 10.dp))
                                }
                            }
                        }
                        2 -> {
                            Text("Bring your music", style = BopType.Display, color = Bop.Text)
                            Spacer(Modifier.height(8.dp))
                            Text("Both optional. Your likes, playlists and mixes come along; Laya keeps only the sign-in on this phone.", style = BopType.Body, color = Bop.Text2)
                            Spacer(Modifier.height(24.dp))
                            ConnectRow("YouTube Music", "Your Home, likes and history") { done(); app.nav.navigate(Routes.SIGN_IN) }
                            Spacer(Modifier.height(12.dp))
                            ConnectRow("Spotify", "Your playlists, Canvas and Spotify's catalogue") { done(); app.nav.navigate(Routes.SPOTIFY_LOGIN) }
                        }
                        else -> {
                            Text("Make it yours", style = BopType.Display, color = Bop.Text)
                            Spacer(Modifier.height(8.dp))
                            Text("Light, dark or true black. More looks, fonts and icons in Settings › Appearance.", style = BopType.Body, color = Bop.Text2)
                            Spacer(Modifier.height(24.dp))
                            val amoled = s.themePack == com.dopdop.bopdop.data.ThemePacks.AMOLED_ID
                            listOf("Auto" to ThemeMode.SYSTEM, "Light" to ThemeMode.LIGHT, "Dark" to ThemeMode.DARK, "AMOLED" to null).forEach { (label, mode) ->
                                val on = if (mode == null) amoled else !amoled && s.themeMode == mode
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(16.dp))
                                    .background(if (on) Bop.Ink else Bop.Veil.copy(alpha = 0.6f))
                                    .bounceClick {
                                        LibraryStore.updateSettings { st ->
                                            if (mode == null) st.copy(themePack = com.dopdop.bopdop.data.ThemePacks.AMOLED_ID)
                                            else st.copy(themeMode = mode, themePack = if (amoled) "" else st.themePack)
                                        }
                                    }.padding(horizontal = 18.dp, vertical = 15.dp)) {
                                    Text(label, style = BopType.BodyStrong, color = if (on) Bop.OnInk else Bop.Text)
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(if (pager.currentPage == 3) "Start listening" else if (pager.currentPage == 0) "Get started" else "Next",
                    style = BopType.Headline, color = Bop.OnInk, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Bop.Ink).bounceClick { next() }.padding(vertical = 16.dp))
            }
        }
    }
}

@Composable
private fun ConnectRow(name: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Bop.Veil.copy(alpha = 0.6f)).bounceClick(0.98f, onClick = onClick)
        .padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Connect $name", style = BopType.BodyStrong, color = Bop.Text)
            Text(sub, style = BopType.Caption, color = Bop.Text2)
        }
        Box(Modifier.size(30.dp).clip(CircleShape).background(Bop.Ink), contentAlignment = Alignment.Center) {
            Text("›", style = BopType.Headline, color = Bop.OnInk)
        }
    }
}

private val ONBOARD_LANGS = listOf("hindi", "english", "punjabi", "tamil", "telugu", "marathi", "gujarati", "bengali", "kannada", "malayalam", "bhojpuri", "urdu")
