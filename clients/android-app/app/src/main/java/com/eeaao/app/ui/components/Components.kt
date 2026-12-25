package com.eeaao.app.ui.components

import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.eeaao.app.core.data.GeofenceItem
import com.eeaao.app.core.theme.EeaaoColors
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    padding: Dp = 14.dp,
    cornerRadius: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = EeaaoColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = p.surface,
        border = BorderStroke(1.dp, p.border),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun DarkAnchorCard(
    modifier: Modifier = Modifier,
    padding: Dp = 18.dp,
    cornerRadius: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = EeaaoColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = p.darkClock,
        border = BorderStroke(1.dp, p.darkOutline),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

enum class PillTone { Neutral, Ok, Warn, Error, Info, Accent }

@Composable
fun StatusPill(
    text: String,
    tone: PillTone = PillTone.Neutral,
    showDot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    val (bg, fg) = when (tone) {
        PillTone.Ok -> p.okSoft to p.ok
        PillTone.Warn -> p.warnSoft to p.warn
        PillTone.Error -> p.errSoft to p.err
        PillTone.Info -> p.infoSoft to p.info
        PillTone.Accent -> p.accentSoft to p.accent
        PillTone.Neutral -> p.subtle to p.textMuted
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showDot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg)
            )
        }
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = EeaaoColors.current.border)
}

@Composable
fun ThinProgressBar(
    fraction: Float,
    color: Color,
    trackColor: Color = EeaaoColors.current.border,
    height: Dp = 6.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = trackColor, size = size, cornerRadius = r)
        if (clamped > 0f) {
            drawRoundRect(
                color = color,
                size = Size(size.width * clamped, size.height),
                cornerRadius = r
            )
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = EeaaoColors.current.textSoft, fontSize = 12.5.sp)
    }
}

@Composable
fun BrandMark(size: Dp = 28.dp, onDark: Boolean = false) {
    val p = EeaaoColors.current
    val bg = if (onDark) p.darkClock else p.darkPanel
    Surface(
        shape = RoundedCornerShape(size * 0.24f),
        color = bg,
        border = if (onDark) BorderStroke(1.dp, p.darkOutline) else null,
        modifier = Modifier.size(size)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val stroke = (w * 0.085f).coerceAtLeast(1.8f)
            val start = w * 0.22f
            drawLine(
                color = p.onDark,
                start = Offset(start, h * 0.30f),
                end = Offset(w * 0.78f, h * 0.30f),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = p.onDark,
                start = Offset(start, h * 0.50f),
                end = Offset(w * 0.62f, h * 0.50f),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = p.onDark,
                start = Offset(start, h * 0.70f),
                end = Offset(w * 0.78f, h * 0.70f),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
    }
}

@Composable
fun OutlinedSoftField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    val p = EeaaoColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = p.textSoft, fontSize = 13.sp) },
        singleLine = singleLine,
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent,
            unfocusedBorderColor = p.border,
            focusedContainerColor = p.surface,
            unfocusedContainerColor = p.subtle,
            focusedTextColor = p.textPrimary,
            unfocusedTextColor = p.textPrimary,
        ),
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * Lightweight OpenStreetMap view (osmdroid, zero Google Play Services SDK)
 * styled with a soft desaturated warm-paper filter matching the Stitch mockup.
 */
@Composable
fun OsmLiteMapCard(
    deviceLabel: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double,
    geofences: List<GeofenceItem>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val p = EeaaoColors.current
    var mapRef by remember { mutableStateOf<MapView?>(null) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, p.border, RoundedCornerShape(14.dp))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                MapView(ctx).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                    // Soft desaturated filter so OSM blends cleanly with EEAAO warm-paper aesthetic
                    val matrix = ColorMatrix().apply { setSaturation(0.32f) }
                    overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(matrix))
                    controller.setZoom(15.5)
                    controller.setCenter(GeoPoint(latitude, longitude))
                    mapRef = this
                }
            },
            update = { mv ->
                mv.overlays.clear()
                val point = GeoPoint(latitude, longitude)

                // Device accuracy circle
                val accCircle = Polygon(mv).apply {
                    points = Polygon.pointsAsCircle(point, accuracyMeters.coerceAtLeast(15.0))
                    fillPaint.color = android.graphics.Color.argb(45, 91, 118, 163)
                    outlinePaint.color = android.graphics.Color.argb(140, 91, 118, 163)
                    outlinePaint.strokeWidth = 2f
                }
                mv.overlays.add(accCircle)

                // Geofences
                geofences.forEach { gf ->
                    val circle = Polygon(mv).apply {
                        points = Polygon.pointsAsCircle(GeoPoint(gf.latitude, gf.longitude), gf.radiusM)
                        fillPaint.color = android.graphics.Color.argb(28, 46, 125, 84)
                        outlinePaint.color = android.graphics.Color.argb(120, 46, 125, 84)
                        outlinePaint.strokeWidth = 2f
                    }
                    mv.overlays.add(circle)
                }

                val marker = Marker(mv).apply {
                    position = point
                    title = deviceLabel
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                mv.overlays.add(marker)
                mv.controller.setCenter(point)
                mv.invalidate()
            }
        )

        // Floating device label chip
        StatusPill(
            text = deviceLabel,
            tone = PillTone.Accent,
            showDot = true,
            modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
        )

        // Minimal floating zoom & recenter controls
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MiniMapIconButton(Icons.Outlined.Add) { mapRef?.controller?.zoomIn() }
            MiniMapIconButton(Icons.Outlined.Remove) { mapRef?.controller?.zoomOut() }
            MiniMapIconButton(Icons.Outlined.MyLocation) {
                mapRef?.controller?.animateTo(GeoPoint(latitude, longitude))
            }
        }

        // Open in external maps app via geo: intent
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .clickable {
                    val uri = Uri.parse("geo:$latitude,$longitude?q=$latitude,$longitude(${Uri.encode(deviceLabel)})")
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                },
            shape = RoundedCornerShape(999.dp),
            color = p.surface.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, p.border)
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Buka Peta", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, modifier = Modifier.size(13.dp), tint = p.textMuted)
            }
        }
    }
}

@Composable
private fun MiniMapIconButton(icon: ImageVector, onClick: () -> Unit) {
    val p = EeaaoColors.current
    Surface(
        modifier = Modifier.size(30.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = p.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, p.border)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = p.textPrimary, modifier = Modifier.size(16.dp))
        }
    }
}

enum class AppTab(val label: String, val icon: ImageVector) {
    Home("Beranda", Icons.Outlined.Home),
    Planner("Agenda", Icons.Outlined.CalendarMonth),
    AI("AI", Icons.Outlined.AutoAwesome),
    Monitor("Monitor", Icons.AutoMirrored.Outlined.ShowChart),
    Hub("Pengaturan", Icons.Outlined.Hub),
}

@Composable
fun FloatingBottomNav(
    activeTab: AppTab,
    pendingApprovals: Int,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = p.surface,
            border = BorderStroke(1.dp, p.border),
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) p.accentSoft else Color.Transparent)
                            .clickable { onSelect(tab) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box {
                                Icon(
                                    tab.icon,
                                    contentDescription = tab.label,
                                    tint = if (selected) p.accent else p.textMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (tab == AppTab.AI && pendingApprovals > 0) {
                                    Box(
                                        Modifier
                                            .size(7.dp)
                                            .align(Alignment.TopEnd)
                                            .clip(CircleShape)
                                            .background(p.warn)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                tab.label,
                                fontSize = 10.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) p.accent else p.textMuted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MonoText(text: String, modifier: Modifier = Modifier, color: Color = EeaaoColors.current.textMuted) {
    Text(text, modifier = modifier, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = color)
}

/**
 * Zero-recomposition draw-phase shimmer placeholder for smooth loading states.
 */
fun Modifier.shimmerLoading(): Modifier = composed {
    val p = EeaaoColors.current
    val base = p.subtle
    val highlight = p.border
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX"
    )
    drawBehind {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(base, highlight, base),
                start = Offset(x, 0f),
                end = Offset(x + 280f, 180f)
            )
        )
    }
}

@Composable
fun SkeletonCard(height: Dp = 92.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .shimmerLoading()
    )
}

@Composable
fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        if (actionLabel != null && onAction != null) {
            Text(
                actionLabel,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
fun ErrorBanner(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = p.errSoft,
        border = BorderStroke(1.dp, p.err.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Outlined.ErrorOutline, null, tint = p.err, modifier = Modifier.size(18.dp))
            Text(message, color = p.err, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            if (onRetry != null) {
                Text(
                    "Coba lagi",
                    color = p.err,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onRetry).padding(4.dp)
                )
            }
        }
    }
}

@Composable
fun CompactNavigationBar(
    activeTab: AppTab,
    pendingApprovals: Int,
    onSelect: (AppTab) -> Unit,
) {
    val p = EeaaoColors.current
    Surface(
        color = p.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column {
            HairlineDivider()
            NavigationBar(
                containerColor = p.surface,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets.navigationBars,
                modifier = Modifier.heightIn(min = 62.dp)
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { onSelect(tab) },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (tab == AppTab.AI && pendingApprovals > 0) {
                                        Badge(containerColor = p.warn, contentColor = Color.White) {
                                            Text(pendingApprovals.coerceAtMost(9).toString(), fontSize = 10.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(21.dp))
                            }
                        },
                        label = {
                            Text(
                                tab.label,
                                fontSize = 10.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = p.accent,
                            selectedTextColor = p.accent,
                            indicatorColor = p.accentSoft,
                            unselectedIconColor = p.textMuted,
                            unselectedTextColor = p.textMuted,
                        )
                    )
                }
            }
        }
    }
}
