package dev.johboh.workouttracker.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.johboh.workouttracker.AppContainer
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.R
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.Training
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.Rotation
import dev.johboh.workouttracker.domain.stats.Estimate
import dev.johboh.workouttracker.domain.stats.Weeks
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.PlateHint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest

/** What the widget shows. */
data class WidgetState(
    /** A workout in progress. */
    val running: Running? = null,
    val next: Rotation.Next? = null,
    val estimateMs: Long? = null,
    val week: Weeks.Week = Weeks.Week(0, 1, 0),
) {
    /** [name] and sets [done] of [total]; [card] is what is being trained, null when nothing is left. */
    data class Running(val name: String, val done: Int, val total: Int, val editing: Boolean, val card: SetCard? = null)

    companion object {
        fun flow(c: AppContainer): Flow<WidgetState> = combine(upNext(c), running(c)) { state, running -> state.copy(running = running) }

        @OptIn(ExperimentalCoroutinesApi::class)
        private fun upNext(c: AppContainer): Flow<WidgetState> =
            combine(c.templates.observeAll(), c.history.observeWorkouts()) { t, w -> t to w }
                .mapLatest { (templates, workouts) ->
                    val now = c.clock.now()
                    val next = Training.upNext(templates, workouts, now)
                    val estimate = next?.let { n ->
                        templates.firstOrNull { it.id == n.templateId }?.let { Estimate.of(it.template, c.history.recentDurations(it.template.name)).ms }
                    }
                    WidgetState(next = next, estimateMs = estimate, week = Training.week(workouts, now))
                }

        private fun running(c: AppContainer): Flow<Running?> =
            combine(c.sessions.session, c.exercises.observeHowLogged(), c.settings.bars) { s, how, bars ->
                s?.let {
                    Running(
                        name = it.name,
                        done = it.sets.count { set -> set.done },
                        total = it.sets.count(),
                        editing = it.mode != SessionMode.Live,
                        card = SetCard.of(it, c.clock.now(), how, bars),
                    )
                }
            }
    }
}

/**
 * The home-screen widget: "Up next: Day A" with Start, and this week's count against the usual and
 * the streak. During a workout, the exercise being trained with its sets, which can be ticked here.
 */
class WorkoutWidget : GlanceAppWidget() {
    /** Drawn for the size it has: more room shows the sets as large as the workout does. */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        val initial = WidgetState.flow(c).first()
        provideContent {
            val state by remember { WidgetState.flow(c) }.collectAsState(initial)
            GlanceTheme { Content(state) }
        }
    }

    companion object {
        /** Redraws the widgets, if any are placed. */
        suspend fun refresh(context: Context) {
            if (GlanceAppWidgetManager(context).getGlanceIds(WorkoutWidget::class.java).isNotEmpty()) {
                WorkoutWidget().updateAll(context)
            }
        }
    }
}

class WorkoutWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = WorkoutWidget()
}

/** A set's circle was tapped: the set becomes done, or not done again. */
class TickSet : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val workout = parameters[WORKOUT] ?: return
        val set = parameters[SET] ?: return
        context.container.ticker.set(workout, set, parameters[DONE] ?: true)
        WorkoutWidget.refresh(context)
    }

    companion object {
        val WORKOUT = ActionParameters.Key<String>("workout")
        val SET = ActionParameters.Key<Long>("set")
        val DONE = ActionParameters.Key<Boolean>("done")
    }
}

private val START = ActionParameters.Key<String>(MainActivity.EXTRA_START_TEMPLATE)

@Composable
internal fun Content(state: WidgetState) {
    val colors = GlanceTheme.colors
    val small = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp)
    val title = TextStyle(color = colors.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    val open = actionStartActivity<MainActivity>()
    state.running?.card?.let { card ->
        TrainingCard(card, "${state.running.done} / ${state.running.total}", open)
        return
    }
    Column(
        GlanceModifier.fillMaxSize().background(colors.widgetBackground).cornerRadius(16.dp).padding(14.dp).clickable(open),
    ) {
        val running = state.running
        val next = state.next
        when {
            running != null -> {
                Text(if (running.editing) "Editing a workout" else "Workout in progress", style = small)
                Text(running.name, style = title, maxLines = 2)
                val all = running.total > 0 && running.done == running.total && !running.editing
                Text(if (all) "All ${running.total} sets done" else "${running.done} / ${running.total} sets", style = small)
            }
            next != null -> {
                Text(listOfNotNull("Up next", Training.rotationName(next)).joinToString(" · "), style = small, maxLines = 1)
                Text(next.short, style = title, maxLines = 2)
                val details = listOfNotNull(next.lastDoneAt?.let { "last done ${Formats.shortDay(it)}" }, state.estimateMs?.let(Estimate::short))
                if (details.isNotEmpty()) Text(details.joinToString(" · "), style = small, maxLines = 1)
            }
            else -> {
                Text("Workout Tracker", style = small)
                Text("Nothing up next", style = title)
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            when {
                running != null -> Button(if (running.total > 0 && running.done == running.total && !running.editing) "Finish" else "Resume", onClick = open)
                next != null -> Button("Start", onClick = actionStartActivity<MainActivity>(actionParametersOf(START to next.templateId)))
                else -> Button("Open", onClick = open)
            }
            Spacer(GlanceModifier.width(10.dp))
            Text(Training.weekText(state.week), style = small, maxLines = 2)
        }
    }
}

/** The green of a done set's number, as in the workout. */
private val DONE_GREEN = ColorProvider(day = Color(0xFF2E7D32), night = Color(0xFF81C784))

/** The exercise (or round) being trained: its sets scroll when they do not all fit. */
@Composable
private fun TrainingCard(card: SetCard, progress: String, open: Action) {
    val colors = GlanceTheme.colors
    val small = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp)
    val large = LocalSize.current.height >= LARGE_FROM
    Column(
        GlanceModifier.fillMaxSize().background(colors.widgetBackground).cornerRadius(16.dp).padding(horizontal = 12.dp, vertical = 10.dp).clickable(open),
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                card.title,
                style = TextStyle(color = colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(8.dp))
            Text(progress, style = small, maxLines = 1)
        }
        card.details?.let { Text(it, style = small, maxLines = 1) }
        Spacer(GlanceModifier.height(4.dp))
        LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
            items(card.rows, itemId = { it.setId }) { row -> SetLine(card.clientId, row, large, open) }
        }
    }
}

@Composable
private fun SetLine(clientId: String, row: SetCard.Row, large: Boolean, open: Action) {
    val colors = GlanceTheme.colors
    val small = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp)
    val height = if (large) 44.dp else 36.dp
    Column(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp).clickable(open)) {
        row.exercise?.let {
            Text(
                it,
                style = TextStyle(color = colors.onSurface, fontSize = 12.sp, fontWeight = if (row.next) FontWeight.Bold else FontWeight.Normal),
                maxLines = 1,
                modifier = GlanceModifier.padding(start = height + 6.dp),
            )
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                GlanceModifier
                    .size(height)
                    .background(ImageProvider(if (row.done) R.drawable.widget_set_done else R.drawable.widget_set))
                    .clickable(
                        actionRunCallback<TickSet>(
                            actionParametersOf(TickSet.WORKOUT to clientId, TickSet.SET to row.setId, TickSet.DONE to !row.done),
                        ),
                    )
                    .semantics { contentDescription = if (row.done) "Set ${row.label}, done" else "Set ${row.label}, mark done" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    row.label,
                    style = TextStyle(
                        color = if (row.done) DONE_GREEN else colors.onSurfaceVariant,
                        fontSize = 14.sp,
                        fontWeight = if (row.done) FontWeight.Bold else FontWeight.Medium,
                    ),
                )
            }
            row.cells.forEach { cell ->
                Spacer(GlanceModifier.width(6.dp))
                ValueBox(cell, row.done, stacked = large || row.cells.size > 2, GlanceModifier.defaultWeight().height(height))
            }
        }
        // In a small widget another set is worth more than "Same".
        row.hint?.takeIf { large || it != PlateHint.SAME }?.let { Text(it, style = small, maxLines = 1, modifier = GlanceModifier.padding(start = height + 6.dp)) }
    }
}

/** A value and its unit: one above the other as in the workout, or side by side to save height. */
@Composable
private fun ValueBox(cell: SetCard.Cell, done: Boolean, stacked: Boolean, modifier: GlanceModifier) {
    val colors = GlanceTheme.colors
    val value = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val unit = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)
    Box(
        modifier.background(if (done) colors.primaryContainer else colors.surface).cornerRadius(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (stacked) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(cell.value, style = value, maxLines = 1)
                Text(cell.unit, style = unit, maxLines = 1)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(cell.value, style = value, maxLines = 1)
                Spacer(GlanceModifier.width(3.dp))
                Text(cell.unit, style = unit, maxLines = 1)
            }
        }
    }
}

/** From this height the sets are drawn as large as in the workout. */
private val LARGE_FROM = 260.dp
