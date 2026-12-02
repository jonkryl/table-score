package com.jonkryl.tablescore

import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.jonkryl.tablescore.core.Game
import com.jonkryl.tablescore.core.ScoreRepository
import com.jonkryl.tablescore.core.WinDirection
import com.jonkryl.tablescore.core.WinRule
import org.hamcrest.CoreMatchers.containsString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BacklogJourneysTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetScores() {
        listOf("", ".bak", ".new").forEach { suffix -> context.deleteFile(ScoreRepository.FILE_NAME + suffix) }
    }

    @Test
    fun eightPlayersStayReadableAfterRotationAndTheirGameDoesNotChange() {
        val names = listOf("Luna", "Atlas", "Nova", "Rook", "Mochi", "Rio", "Echo", "Iris")
        val repo = ScoreRepository(context)
        val created = repo.newGame(names)
        created.players.forEachIndexed { index, player -> repo.addPoints(player.id, index + 10L) }
        repo.nextRound()
        created.players.forEachIndexed { index, player -> repo.addPoints(player.id, index + 1L) }
        val before = requireNotNull(repo.activeGame)
        val device = UiDevice.getInstance(instrumentation)
        try {
            device.setOrientationNatural()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                tap(R.id.open_table_mode)
                onView(withId(R.id.table_round_label)).check(matches(withText(context.getString(R.string.round_title, 2))))
                device.setOrientationLeft()
                waitForLandscape(scenario)
                scenario.onActivity { activity ->
                    val root = activity.findViewById<View>(android.R.id.content)
                    assertEquals(context.getString(R.string.round_title, 2),
                        activity.findViewById<TextView>(R.id.table_round_label).text.toString())
                    val positions = before.players.map { player ->
                        val score = context.getString(R.string.score_description, player.name,
                            before.total(player.id).toString(), before.currentRound.points.getValue(player.id).toString())
                        val card = requireNotNull(find(root) { it.contentDescription == score })
                        val label = requireNotNull(find(card) { (it as? TextView)?.text == player.name })
                        val visible = Rect()
                        assertTrue("${player.name} must be fully visible", label.getGlobalVisibleRect(visible) && visible.height() == label.height)
                        IntArray(2).also(label::getLocationOnScreen)
                    }
                    assertEquals(1, positions.take(4).map { it[1] }.distinct().size)
                    assertEquals(1, positions.drop(4).map { it[1] }.distinct().size)
                    assertTrue(positions[4][1] > positions[0][1])
                    assertTrue(positions.take(4).zipWithNext().all { (left, right) -> left[0] < right[0] })
                    assertTrue(positions.drop(4).zipWithNext().all { (left, right) -> left[0] < right[0] })
                    assertFalse(find(root) { it.id == R.id.score_plus_0 } != null)
                }
                assertEquals(before, savedGame())
                onView(withId(R.id.close_table_mode)).perform(click())
                onView(withId(R.id.round_label)).check(matches(withText(context.getString(R.string.round_title, 2))))
                assertEquals(before, savedGame())
            }
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }

    @Test
    fun correctionCancelAndUndoPreserveCurrentRoundBeforeTargetFinishAndRematch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap(R.id.new_game_button)
            fill(R.id.player_name_input_0, "Luna")
            fill(R.id.player_name_input_1, "Atlas")
            tap(R.id.win_rule_lower)
            fill(R.id.win_rule_target, "-8")
            tap(R.id.start_game_button)
            assertEquals(WinRule(WinDirection.LOWER, -8L), savedGame().rule)
            repeat(2) { tap(R.id.score_plus_0) }
            tap(R.id.score_plus_1)
            tap(R.id.round_button)
            tap(R.id.score_plus_0)
            val before = savedGame()
            val first = before.players[0]
            assertEquals(2, before.currentRound.number)

            openCorrection(first.name)
            onView(withContentDescription(context.getString(R.string.add_one, first.name)))
                .inRoot(isDialog()).perform(click())
            onView(withId(R.id.correct_exact_value)).inRoot(isDialog()).check(matches(withText("3")))
            dialogButton(R.string.cancel)
            assertEquals(before, savedGame())

            chooseFirstRoundAndPlayer(first.name)
            onView(withId(R.id.correct_exact_value)).inRoot(isDialog()).perform(replaceText("5"), closeSoftKeyboard())
            dialogButton(R.string.save)
            val corrected = savedGame()
            assertEquals(5L, corrected.rounds.first().points.getValue(first.id))
            assertEquals(6L, corrected.total(first.id))
            assertEquals(before.currentRound, corrected.currentRound)
            dialogButton(R.string.close)
            scenario.recreate()
            onView(withId(R.id.score_value_0)).check(matches(withText("6")))
            assertEquals(corrected, savedGame())
            onView(withId(R.id.undo_button)).perform(click())
            assertEquals(before, savedGame())

            addExactPoints("-12")
            onView(withText(R.string.target_reached)).inRoot(isDialog()).check(matches(withText(R.string.target_reached)))
            dialogButton(R.string.cancel)
            assertFalse(savedGame().isFinished)
            assertEquals(-9L, savedGame().total(first.id))
            addExactPoints("2")
            addExactPoints("-1")
            onView(withText(R.string.target_reached)).inRoot(isDialog()).check(matches(withText(R.string.target_reached)))
            dialogButton(R.string.finish_confirm)
            val completed = savedGame()
            assertTrue(completed.isFinished)
            assertEquals(listOf(first.id), completed.winnerIds)

            tap(R.id.rematch_button)
            onView(withText(containsString("Luna\nAtlas"))).inRoot(isDialog())
                .check(matches(withText(containsString("Luna\nAtlas"))))
            dialogButton(R.string.start_game)
            val after = ScoreRepository(context).state
            val rematch = requireNotNull(after.activeGame)
            assertNotEquals(completed.id, rematch.id)
            assertEquals(completed.players.map { it.name }, rematch.players.map { it.name })
            assertEquals(1, rematch.currentRound.number)
            assertTrue(rematch.totals.values.all { it == 0L })
            assertEquals(completed, after.games.single { it.id == completed.id })
        }
    }

    private fun savedGame(): Game = requireNotNull(ScoreRepository(context).activeGame)
    private fun tap(id: Int) = onView(withId(id)).perform(scrollTo(), click())
    private fun fill(id: Int, value: String) = onView(withId(id)).perform(scrollTo(), replaceText(value), closeSoftKeyboard())
    private fun dialogButton(text: Int) = onView(withText(text)).inRoot(isDialog()).perform(click())

    private fun openCorrection(player: String) {
        onView(withText(R.string.view_rounds)).perform(scrollTo(), click())
        chooseFirstRoundAndPlayer(player)
    }

    private fun chooseFirstRoundAndPlayer(player: String) {
        onView(withId(R.id.correct_round_button)).inRoot(isDialog()).perform(scrollTo(), click())
        onView(withText(context.getString(R.string.round_title, 1))).inRoot(isDialog()).perform(click())
        onView(withText(context.getString(R.string.correction_player, player, "2"))).inRoot(isDialog()).perform(click())
    }

    private fun addExactPoints(value: String) {
        tap(R.id.score_exact_0)
        onView(withId(R.id.exact_points_input)).inRoot(isDialog()).perform(replaceText(value), closeSoftKeyboard())
        onView(withId(R.id.exact_apply_button)).inRoot(isDialog()).perform(click())
    }

    private fun waitForLandscape(scenario: ActivityScenario<MainActivity>) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { activity ->
                ready = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                    activity.findViewById<View>(R.id.table_round_label) != null
            }
            if (ready) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Expected the retained scoreboard in landscape orientation")
    }

    private fun find(view: View, predicate: (View) -> Boolean): View? {
        if (predicate(view)) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            find(view.getChildAt(index), predicate)?.let { return it }
        }
        return null
    }
}
