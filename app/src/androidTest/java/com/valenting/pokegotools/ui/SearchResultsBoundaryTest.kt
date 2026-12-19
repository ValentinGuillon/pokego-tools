package com.valenting.pokegotools.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.valenting.pokegotools.ui.namegiver.SearchResultsBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchResultsBoundaryTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun resultSwipesNeverScrollTheFormEvenAtEitherBoundary() {
        lateinit var form: ScrollState
        lateinit var results: LazyListState
        composeRule.setContent {
            form = rememberScrollState(initial = 24)
            results = rememberLazyListState(initialFirstVisibleItemIndex = 2)
            Column(Modifier.fillMaxWidth().height(320.dp).verticalScroll(form)) {
                Spacer(Modifier.height(40.dp))
                SearchResultsBoundary(Modifier.fillMaxWidth()) {
                    LazyColumn(Modifier.fillMaxWidth().height(144.dp).testTag("boundary-results"),
                        state = results, overscrollEffect = null) {
                        items(6) { index ->
                            Box(Modifier.fillMaxWidth().height(48.dp)) { Text("Result $index") }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(96.dp).testTag("boundary-form-area")) { Text("Form") }
                Spacer(Modifier.height(640.dp))
            }
        }
        composeRule.runOnIdle {
            assertTrue(results.canScrollForward)
            assertEquals(24, form.value)
        }
        fun swipeResults(up: Boolean) {
            composeRule.onNodeWithTag("boundary-results").performTouchInput {
                val low = Offset(centerX, height * .9f)
                val high = Offset(centerX, height * .1f)
                swipe(if (up) low else high, if (up) high else low, durationMillis = 400)
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle { assertEquals(24, form.value) }
        }
        swipeResults(up = true)
        composeRule.runOnIdle { assertFalse(results.canScrollForward) }
        // Even a completely new swipe at the bottom cannot scroll the form.
        swipeResults(up = true)
        repeat(3) { swipeResults(up = false) }
        composeRule.runOnIdle { assertFalse(results.canScrollBackward) }
        swipeResults(up = false)
        // A gesture outside the results must still scroll the surrounding form.
        composeRule.onNodeWithTag("boundary-form-area").performTouchInput {
            swipe(Offset(centerX, height * .9f), Offset(centerX, height * .1f), durationMillis = 400)
        }
        composeRule.runOnIdle { assertTrue(form.value > 24) }
    }

    @Test fun aShortListDoesNotScrollTheFormEither() {
        lateinit var form: ScrollState
        lateinit var results: LazyListState
        composeRule.setContent {
            form = rememberScrollState(initial = 24)
            results = rememberLazyListState()
            Column(Modifier.fillMaxWidth().height(320.dp).verticalScroll(form)) {
                Spacer(Modifier.height(40.dp))
                SearchResultsBoundary(Modifier.fillMaxWidth()) {
                    LazyColumn(Modifier.fillMaxWidth().height(144.dp).testTag("short-results"),
                        state = results, overscrollEffect = null) {
                        items(2) { index ->
                            Box(Modifier.fillMaxWidth().height(48.dp)) { Text("Result $index") }
                        }
                    }
                }
                Spacer(Modifier.height(640.dp))
            }
        }
        composeRule.runOnIdle {
            assertFalse(results.canScrollForward)
            assertFalse(results.canScrollBackward)
            assertEquals(24, form.value)
        }
        for (up in listOf(true, false)) {
            composeRule.onNodeWithTag("short-results").performTouchInput {
                val low = Offset(centerX, height * .9f)
                val high = Offset(centerX, height * .1f)
                swipe(if (up) low else high, if (up) high else low, durationMillis = 400)
            }
            composeRule.runOnIdle { assertEquals(24, form.value) }
        }
    }
}
