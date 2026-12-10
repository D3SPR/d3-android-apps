package dev.d3spr.darkfield.calendar.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.CutOut
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Pages either side of today's month or week: far enough to never reach the end. */
private const val CENTER = 1200

/** Up to three calendar colours per day, for the bars under each date. */
internal fun barsByDay(occ: List<Occurrence>, look: Look, zone: ZoneId): Map<LocalDate, List<Color>> {
    val m = HashMap<LocalDate, LinkedHashSet<Color>>()
    for (o in occ) {
        if (o.calendarId in look.settings.hidden) continue
        val c = look.color(o)
        var d = o.firstDay(zone)
        val last = o.lastDay(zone)
        // A long event only needs its days inside the loaded window; cap the walk.
        var n = 0
        while (!d.isAfter(last) && n++ < 120) {
            m.getOrPut(d) { LinkedHashSet() }.add(c)
            d = d.plusDays(1)
        }
    }
    return m.mapValues { it.value.take(3) }
}

/** What a day cell is: today (accent block), picked (wash), quick add's target (dashed accent). */
internal data class Marks(val today: LocalDate, val selected: LocalDate?, val target: LocalDate?)

internal fun LocalDate.weekStart(start: DayOfWeek): LocalDate = with(TemporalAdjusters.previousOrSame(start))

/**
 * The cut-out: the month (or one week) as a grid of dates with colour bars.
 * Swipe for the next month or week; spread two fingers for the week, pinch
 * them together for the month. While quick add has a day, the grid narrows
 * to that day's week and marks it.
 */
@Composable
internal fun Grid(
    view: View,
    weekStart: DayOfWeek,
    bars: Map<LocalDate, List<Color>>,
    target: LocalDate?,
    onMonth: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
    onMode: (Mode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val marks = Marks(LocalDate.now(), view.selected.takeIf { target == null || it != target }, target)
    CutOut(
        modifier
            .pinch(onSpread = { onMode(Mode.WEEK) }, onSqueeze = { onMode(Mode.MONTH) })
            .animateContentSize(DarkfieldMotion.enter()),
        contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 8.dp),
    ) {
        Header(weekStart, target?.dayOfWeek)
        when {
            target != null -> WeekRow(target.weekStart(weekStart), null, bars, marks, onSelect)
            view.mode == Mode.WEEK -> WeekPager(view, weekStart, bars, marks, onSelect)
            else -> MonthPager(view, weekStart, bars, marks, onMonth, onSelect)
        }
    }
}

@Composable
private fun Header(weekStart: DayOfWeek, lit: DayOfWeek?) {
    val c = Darkfield.colors
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        weekDays(weekStart).forEach { d ->
            Text(
                d.initial().uppercase(), Modifier.weight(1f),
                color = if (d == lit) c.accent else c.inkDim,
                style = Darkfield.type.band.copy(fontWeight = if (d == lit) FontWeight.Bold else FontWeight.Normal),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MonthPager(
    view: View, weekStart: DayOfWeek, bars: Map<LocalDate, List<Color>>, marks: Marks,
    onMonth: (YearMonth) -> Unit, onSelect: (LocalDate) -> Unit,
) {
    val base = remember { YearMonth.now() }
    fun pageOf(m: YearMonth) = CENTER + ChronoUnit.MONTHS.between(base, m).toInt()
    val pager = rememberPagerState(initialPage = pageOf(view.month)) { CENTER * 2 }
    val month by rememberUpdatedState(onMonth)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { month(base.plusMonths((it - CENTER).toLong())) }
    }
    LaunchedEffect(view.month) {
        val p = pageOf(view.month)
        if (p != pager.currentPage) pager.animateScrollToPage(p)
    }
    HorizontalPager(pager, beyondViewportPageCount = 1, verticalAlignment = Alignment.Top) { page ->
        val m = base.plusMonths((page - CENTER).toLong())
        val first = m.atDay(1).weekStart(weekStart)
        // Always six weeks, so the cut-out doesn't jump between months.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(6) { w -> WeekRow(first.plusWeeks(w.toLong()), m, bars, marks, onSelect) }
        }
    }
}

@Composable
private fun WeekPager(view: View, weekStart: DayOfWeek, bars: Map<LocalDate, List<Color>>, marks: Marks, onSelect: (LocalDate) -> Unit) {
    val base = remember(weekStart) { LocalDate.now().weekStart(weekStart) }
    fun pageOf(d: LocalDate) = CENTER + ChronoUnit.WEEKS.between(base, d.weekStart(weekStart)).toInt()
    val pager = rememberPagerState(initialPage = pageOf(view.selected)) { CENTER * 2 }
    val selected by rememberUpdatedState(view.selected)
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            // Swiping a week keeps the same weekday picked.
            val week = base.plusWeeks((page - CENTER).toLong())
            if (selected.weekStart(weekStart) != week) {
                select(week.plusDays(ChronoUnit.DAYS.between(selected.weekStart(weekStart), selected)))
            }
        }
    }
    LaunchedEffect(view.selected) {
        val p = pageOf(view.selected)
        if (p != pager.currentPage) pager.animateScrollToPage(p)
    }
    HorizontalPager(pager, beyondViewportPageCount = 1, verticalAlignment = Alignment.Top) { page ->
        WeekRow(base.plusWeeks((page - CENTER).toLong()), null, bars, marks, onSelect)
    }
}

@Composable
private fun WeekRow(start: LocalDate, month: YearMonth?, bars: Map<LocalDate, List<Color>>, marks: Marks, onSelect: (LocalDate) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        repeat(7) { i ->
            val d = start.plusDays(i.toLong())
            DayCell(d, month == null || YearMonth.from(d) == month, bars[d].orEmpty(), marks, { onSelect(d) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, inMonth: Boolean, bars: List<Color>, marks: Marks, onClick: () -> Unit, modifier: Modifier) {
    val c = Darkfield.colors
    val today = day == marks.today
    val picked = day == marks.selected && !today
    val target = day == marks.target
    val wash = c.ink.copy(alpha = 0.12f)
    val bg by animateColorAsState(
        when { today -> c.accent; picked -> wash; else -> Color.Transparent }, DarkfieldMotion.quick(), label = "day",
    )
    val ink = when {
        today -> c.accentInk
        target -> c.accent
        !inMonth -> c.inkFaint
        else -> c.ink
    }
    val weight = when {
        today || picked || target -> FontWeight.ExtraBold
        inMonth -> FontWeight.Bold
        else -> FontWeight.Normal
    }
    val accent = c.accent
    Column(
        modifier
            .height(46.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = "${day.dateLabel()}${if (bars.isNotEmpty()) ", has events" else ""}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier
                .size(30.dp, 24.dp)
                .then(if (target) Modifier.dashed(accent) else Modifier)
                .background(bg, RoundedCornerShape(DarkfieldSpace.radiusTight)),
            contentAlignment = Alignment.Center,
        ) {
            Text("${day.dayOfMonth}", color = ink, style = Darkfield.type.title.copy(fontWeight = weight))
        }
        Row(Modifier.height(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            bars.forEach { Box(Modifier.size(6.dp, 3.dp).background(if (inMonth) it else it.copy(alpha = 0.4f))) }
        }
    }
}

/** A dashed accent outline just outside the box, like quick add's target in the boards. */
internal fun Modifier.dashed(color: Color, radius: androidx.compose.ui.unit.Dp = DarkfieldSpace.radiusTight, outset: androidx.compose.ui.unit.Dp = 2.dp) =
    drawBehind {
        val o = outset.toPx()
        val w = 1.dp.toPx()
        drawRoundRect(
            color, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(radius.toPx() + o),
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
        )
    }

/**
 * Two-finger spread and pinch, seen before the pager so a pinch never turns
 * into a swipe. One finger passes straight through.
 */
private fun Modifier.pinch(onSpread: () -> Unit, onSqueeze: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        var fired = false
        do {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.changes.count { it.pressed } >= 2) {
                zoom *= e.calculateZoom()
                e.changes.forEach { it.consume() }
                if (!fired && zoom > 1.3f) { fired = true; onSpread() }
                if (!fired && zoom < 0.77f) { fired = true; onSqueeze() }
            }
        } while (e.changes.any { it.pressed })
    }
}
