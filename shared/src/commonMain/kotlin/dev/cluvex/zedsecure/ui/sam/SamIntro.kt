package dev.cluvex.zedsecure.ui.sam

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.cluvex.zedsecure.shared.resources.*
import dev.cluvex.zedsecure.shared.resources.Res
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private data class IntroCard(val icon: DrawableResource, val title: String, val body: String)

private val CARDS = listOf(
    IntroCard(
        Res.drawable.ic_fill_vpn_key,
        "اتصال با یک لمس",
        "دکمهٔ بزرگ صفحهٔ اصلی را بزنید تا وصل شوید. زمان اتصال و سرعت دانلود و آپلود همان‌جا نمایش داده می‌شود.",
    ),
    IntroCard(
        Res.drawable.ic_sam_bar_chart,
        "نشان اشتراک",
        "روزها و حجم باقی‌ماندهٔ اشتراک روی نشان کوچک صفحهٔ اصلی است. با لمس آن جزئیات و دکمهٔ تمدید را می‌بینید.",
    ),
    IntroCard(
        Res.drawable.ic_guard_shield,
        "گاردین",
        "در «تنظیمات › امنیت و ابزارها» تبلیغات، بدافزار و هر دسته‌ای را که نمی‌خواهید مسدود کنید.",
    ),
    IntroCard(
        Res.drawable.ic_sam_help,
        "پشتیبانی",
        "سوالی داشتید به «سوالات متداول» سر بزنید یا با «گزارش مشکل» از پشتیبانی @amirsam1819 کمک بگیرید.",
    ),
)

/** Set once the first-run intro was finished or skipped. */
const val SAM_INTRO_DONE_KEY = "sam_intro_v1"
private const val KEY_DONE = SAM_INTRO_DONE_KEY
private val BG = Color(0xFF0B0C0D)
private val CARD = Color(0xFF17191B)
private val ACCENT = Color(0xFFC7F24E)
private val ON_ACCENT = Color(0xFF15170B)
private val TEXT2 = Color(0xFFB7BBC0)

/** First-run feature intro (4 cards), shown once and skippable. */
@Composable
fun SamIntroHost(enabled: Boolean) {
    val platform = LocalPlatform.current
    var done by remember { mutableStateOf(platform.samPref(KEY_DONE) != null) }
    if (done || !enabled) return
    var index by remember { mutableIntStateOf(0) }
    val finish = {
        platform.setSamPref(KEY_DONE, "1")
        done = true
    }
    Dialog(
        onDismissRequest = finish,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(BG).statusBarsPadding().navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(Res.string.sam_intro_skip),
                    color = TEXT2,
                    fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { finish() }.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            AnimatedContent(targetState = index, label = "sam-intro") { i ->
                val card = CARDS[i]
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(CARD).padding(horizontal = 24.dp, vertical = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(ACCENT),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(card.icon), contentDescription = null, tint = ON_ACCENT, modifier = Modifier.size(42.dp))
                    }
                    Text(card.title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(card.body, color = TEXT2, fontSize = 15.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                CARDS.indices.forEach { i ->
                    Box(
                        Modifier.height(7.dp).width(if (i == index) 22.dp else 7.dp)
                            .clip(RoundedCornerShape(50)).background(if (i == index) ACCENT else Color(0xFF3A3D41)),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            val last = index == CARDS.lastIndex
            Box(
                Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(50)).background(ACCENT)
                    .clickable { if (last) finish() else index++ },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (last) Res.string.sam_intro_done else Res.string.sam_intro_next),
                    color = ON_ACCENT,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
