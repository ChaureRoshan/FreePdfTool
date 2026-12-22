package CHAURE.FreePdfTool.ui

import androidx.compose.foundation.BorderStroke
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Bug
import compose.icons.tablericons.Bulb
import compose.icons.tablericons.Camera
import compose.icons.tablericons.FileExport
import compose.icons.tablericons.FileImport
import compose.icons.tablericons.FileText
import compose.icons.tablericons.Folder
import compose.icons.tablericons.Gauge
import compose.icons.tablericons.Heart
import compose.icons.tablericons.LayoutGrid
import compose.icons.tablericons.Receipt
import compose.icons.tablericons.Search
import compose.icons.tablericons.Settings
import compose.icons.tablericons.Share
import compose.icons.tablericons.ShieldLock
import compose.icons.tablericons.Wand
import compose.icons.tablericons.World
import compose.icons.tablericons.X
import kotlinx.coroutines.launch
import java.util.Locale

/* ============================== premium home screen ============================== */

private const val FEATURE_URL = "https://github.com/ChaureRoshan/FreePdfTool/issues/new?labels=enhancement"
private const val BUG_URL = "https://github.com/ChaureRoshan/FreePdfTool/issues/new?labels=bug"
private const val SPONSOR_URL = "https://github.com/ChaureRoshan"

@Composable
fun HomeScreen(
    onOpenPdf: () -> Unit,
    onOpenTool: (ToolSpec) -> Unit,
    onSettings: () -> Unit,
    error: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedGroup by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val columns = gridColumns()
    val filtered = remember(query, selectedGroup) { filterTools(query, selectedGroup.ifEmpty { null }) }
    // Quick actions (Open PDF / Scan) stay at the top of the home content
    // while browsing categories; only an active search hides the hero.
    val showHero = query.isBlank()
    val dark = isDarkUi()
    val bg = MaterialTheme.colorScheme.background
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.14f else 0.055f)

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, bg, bg)))) {
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(onSettings = onSettings)
            PremiumSearchField(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            CategoryPillRow(
                selected = selectedGroup.ifEmpty { null },
                onSelect = { g ->
                    selectedGroup = g.orEmpty()
                    scope.launch { listState.scrollToItem(0) }
                },
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (error != null) {
                    item(key = "error") { HomeErrorCard(error) }
                }
                if (showHero) {
                    item(key = "hero") {
                        HeroCard(
                            onOpenPdf = onOpenPdf,
                            onScan = { ToolsCatalog.find("scan-pdf")?.let(onOpenTool) },
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        EmptyToolsState(
                            query = query,
                            selectedGroup = selectedGroup,
                            onReset = { query = ""; selectedGroup = "" },
                        )
                    }
                } else {
                    if (query.isNotBlank()) {
                        item(key = "count") {
                            Text(
                                "${filtered.size} tool${if (filtered.size == 1) "" else "s"} found",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    for ((group, sub) in ToolsCatalog.groups) {
                        val tools = filtered.filter { it.group == group }
                        if (tools.isEmpty()) continue
                        item(key = "h:$group") {
                            ToolSectionHeader(
                                group = group,
                                subtitle = sub,
                                count = tools.size,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        toolGridRows(tools, columns, onOpenTool)
                    }
                }
                if (query.isBlank()) {
                    item(key = "support") { SupportFooter(Modifier.padding(top = 8.dp)) }
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(onSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandBadge(size = 42.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "FreePdfTool",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF22C55E)))
                Text(
                    "All-in-one PDF Studio · 100% offline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onSettings,
            shape = CircleShape,
            color = premiumCardColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, premiumBorderColor()),
        ) {
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                Icon(TablerIcons.Settings, "Settings", modifier = Modifier.size(21.dp))
            }
        }
    }
}

@Composable
internal fun BrandBadge(size: Dp = 42.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF7C3AED), Color(0xFFA855F7)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(TablerIcons.FileText, null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
private fun HeroCard(onOpenPdf: () -> Unit, onScan: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF1E3A8A), Color(0xFF4338CA), Color(0xFF7C3AED))))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Color.White.copy(alpha = 0.10f), radius = size.width * 0.42f, center = Offset(size.width, -size.height * 0.08f))
            drawCircle(Color.White.copy(alpha = 0.07f), radius = size.width * 0.32f, center = Offset(size.width * 0.88f, size.height * 1.10f))
            drawCircle(Color(0xFFFBBF24).copy(alpha = 0.18f), radius = size.width * 0.18f, center = Offset(size.width * 0.04f, size.height * 1.02f))
        }
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Surface(shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.14f), contentColor = Color.White) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(TablerIcons.World, null, modifier = Modifier.size(13.dp))
                    Text(
                        "100% OFFLINE · FREE FOREVER",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Every PDF tool.\nRight on your phone.",
                color = Color.White,
                fontSize = 27.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Convert, edit, merge, scan, GST bills & more — nothing leaves your device. No watermark, no sign-up, no ads.",
                color = Color.White.copy(alpha = 0.84f),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
            )
            Spacer(Modifier.height(18.dp))
            // Primary action, then the camera scanner directly underneath it.
            Surface(
                onClick = onOpenPdf,
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                contentColor = Color(0xFF1E1B4B),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(TablerIcons.Folder, null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Open PDF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                onClick = onScan,
                shape = RoundedCornerShape(14.dp),
                color = Color.White.copy(alpha = 0.16f),
                contentColor = Color.White,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.40f)),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(TablerIcons.Camera, null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Scan Photo to PDF", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                HeroStat("${ToolsCatalog.count()}", "Tools", Modifier.weight(1f))
                HeroDivider()
                HeroStat("${ToolsCatalog.groups.size}", "Categories", Modifier.weight(1f))
                HeroDivider()
                HeroStat("0", "Uploads", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Color.White.copy(alpha = 0.68f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun HeroDivider() {
    Box(Modifier.width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.20f)))
}

@Composable
private fun HomeErrorCard(message: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "Couldn't open the PDF: $message",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/* ============================== shared premium pieces ============================== */

@Composable
internal fun isDarkUi(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
internal fun premiumCardColor(): Color =
    if (isDarkUi()) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest

@Composable
internal fun premiumBorderColor(): Color =
    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDarkUi()) 0.50f else 0.60f)

@Composable
internal fun gridColumns(): Int {
    val width = LocalConfiguration.current.screenWidthDp
    return when {
        width >= 840 -> 4
        width >= 600 -> 3
        else -> 2
    }
}

internal data class ToolCategory(
    val group: String?,
    val label: String,
    val accent: Color,
    val count: Int,
)

@Composable
internal fun toolCategories(): List<ToolCategory> {
    val dark = isDarkUi()
    val primary = MaterialTheme.colorScheme.primary
    return remember(dark, primary) {
        val all = ToolsCatalog.all
        fun accent(light: Long, darkColor: Long) = Color(if (dark) darkColor else light)
        listOf(
            ToolCategory(null, "All", primary, all.size),
            ToolCategory(ToolsCatalog.G_FROM_PDF, "From PDF", accent(0xFF2563EB, 0xFF60A5FA), all.count { it.group == ToolsCatalog.G_FROM_PDF }),
            ToolCategory(ToolsCatalog.G_TO_PDF, "To PDF", accent(0xFF059669, 0xFF34D399), all.count { it.group == ToolsCatalog.G_TO_PDF }),
            ToolCategory(ToolsCatalog.G_ORGANIZE, "Organize", accent(0xFFB45309, 0xFFFBBF24), all.count { it.group == ToolsCatalog.G_ORGANIZE }),
            ToolCategory(ToolsCatalog.G_OPTIMIZE, "Optimize", accent(0xFF7C3AED, 0xFFA78BFA), all.count { it.group == ToolsCatalog.G_OPTIMIZE }),
            ToolCategory(ToolsCatalog.G_SECURE, "Secure", accent(0xFFE11D48, 0xFFFB7185), all.count { it.group == ToolsCatalog.G_SECURE }),
            ToolCategory(ToolsCatalog.G_AI, "AI", accent(0xFF9333EA, 0xFFC084FC), all.count { it.group == ToolsCatalog.G_AI }),
            ToolCategory(ToolsCatalog.G_BUSINESS, "Business", accent(0xFF0D9488, 0xFF2DD4BF), all.count { it.group == ToolsCatalog.G_BUSINESS }),
            ToolCategory(ToolsCatalog.G_SHARE, "Scan & Share", accent(0xFF0284C7, 0xFF38BDF8), all.count { it.group == ToolsCatalog.G_SHARE }),
        )
    }
}

@Composable
internal fun groupAccent(group: String): Color =
    toolCategories().firstOrNull { it.group == group }?.accent ?: MaterialTheme.colorScheme.primary

internal fun groupIcon(group: String): ImageVector = when (group) {
    ToolsCatalog.G_FROM_PDF -> TablerIcons.FileExport
    ToolsCatalog.G_TO_PDF -> TablerIcons.FileImport
    ToolsCatalog.G_ORGANIZE -> TablerIcons.LayoutGrid
    ToolsCatalog.G_OPTIMIZE -> TablerIcons.Gauge
    ToolsCatalog.G_SECURE -> TablerIcons.ShieldLock
    ToolsCatalog.G_AI -> TablerIcons.Wand
    ToolsCatalog.G_BUSINESS -> TablerIcons.Receipt
    ToolsCatalog.G_SHARE -> TablerIcons.Share
    else -> TablerIcons.FileText
}

internal fun filterTools(query: String, group: String?): List<ToolSpec> {
    val q = query.trim().lowercase(Locale.ROOT)
    return ToolsCatalog.all.filter { spec ->
        (group == null || spec.group == group) &&
            (q.isEmpty() ||
                spec.title.lowercase(Locale.ROOT).contains(q) ||
                spec.subtitle.lowercase(Locale.ROOT).contains(q) ||
                spec.group.lowercase(Locale.ROOT).contains(q) ||
                spec.badge?.lowercase(Locale.ROOT)?.contains(q) == true)
    }
}

@Composable
internal fun PremiumSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search tools — merge, OCR, GST, chat…",
) {
    val shape = RoundedCornerShape(16.dp)
    val card = premiumCardColor()
    val border = premiumBorderColor()
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier.fillMaxWidth().height(52.dp),
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(card)
                    .border(1.dp, border, shape)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    TablerIcons.Search,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            TablerIcons.X,
                            "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
internal fun CategoryPillRow(
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = toolCategories()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (cat in categories) {
            val isSelected = selected == cat.group
            val accent = cat.accent
            val content = if (isSelected) {
                if (accent.luminance() > 0.32f) Color(0xFF0B1220) else Color.White
            } else {
                MaterialTheme.colorScheme.onSurface
            }
            Surface(
                onClick = { onSelect(cat.group) },
                shape = RoundedCornerShape(50),
                color = if (isSelected) accent else premiumCardColor(),
                contentColor = content,
                border = if (isSelected) null else BorderStroke(1.dp, premiumBorderColor()),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (cat.group != null && !isSelected) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                    }
                    Text(
                        cat.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    Text(
                        cat.count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) content.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolSectionHeader(
    group: String,
    subtitle: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    val accent = groupAccent(group)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(groupIcon(group), null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    group,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Surface(shape = RoundedCornerShape(50), color = accent.copy(alpha = 0.14f), contentColor = accent) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp, fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun LazyListScope.toolGridRows(
    tools: List<ToolSpec>,
    columns: Int,
    onOpen: (ToolSpec) -> Unit,
) {
    val rows = tools.chunked(columns)
    items(rows, key = { row -> "row:" + row.joinToString("|") { it.id } }) { row ->
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (spec in row) {
                ToolGridCard(
                    spec = spec,
                    onClick = { onOpen(spec) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun ToolGridCard(
    spec: ToolSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (spec.unavailable) MaterialTheme.colorScheme.outline else groupAccent(spec.group)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = premiumCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, premiumBorderColor()),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth().padding(13.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.68f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(spec.icon, null, tint = Color.White, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.weight(1f))
                if (spec.badge != null) {
                    Surface(shape = RoundedCornerShape(50), color = accent.copy(alpha = 0.15f), contentColor = accent) {
                        Text(
                            spec.badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 12.sp, letterSpacing = 0.1.sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(11.dp))
            Text(
                spec.title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, lineHeight = 18.sp),
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                spec.subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun EmptyToolsState(
    query: String,
    selectedGroup: String,
    onReset: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 24.dp).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(TablerIcons.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (query.isNotBlank()) "No tool matches “$query”" else "No tools in this category",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Try merge, split, OCR, GST, chat, scan or share.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Surface(
            onClick = onReset,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Text(
                "Clear search & filters",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
internal fun SupportFooter(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    var showLicense by rememberSaveable { mutableStateOf(false) }
    fun openSupport(url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, "No browser available to open GitHub", Toast.LENGTH_LONG).show()
        }
    }
    if (showLicense) {
        val notice = remember(context) {
            context.assets.open("FreePdfTool-Copyright.txt").bufferedReader().use { it.readText() }
        }
        AlertDialog(
            onDismissRequest = { showLicense = false },
            title = { Text("Copyright and licences") },
            text = { Text(notice, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { showLicense = false }) { Text("Close") } },
        )
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = premiumCardColor(),
        border = BorderStroke(1.dp, premiumBorderColor()),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TablerIcons.Heart, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Help make FreePdfTool better", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Request a feature, report a bug or visit the developer’s GitHub profile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SupportAction("Feature", TablerIcons.Bulb, Modifier.weight(1f)) { openSupport(FEATURE_URL) }
                SupportAction("Bug", TablerIcons.Bug, Modifier.weight(1f)) { openSupport(BUG_URL) }
                SupportAction("Sponsor", TablerIcons.Heart, Modifier.weight(1f)) { openSupport(SPONSOR_URL) }
            }
            Text(
                "© 2026 Roshan Chaure · Legal notices",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "View copyright and licence notices") { showLicense = true }.padding(vertical = 10.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SupportAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, premiumBorderColor().copy(alpha = 0.5f)),
        modifier = modifier.height(40.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
