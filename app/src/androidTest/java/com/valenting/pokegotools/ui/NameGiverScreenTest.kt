package com.valenting.pokegotools.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.valenting.pokegotools.calculation.NameGiverDraft
import com.valenting.pokegotools.data.*
import com.valenting.pokegotools.navigation.Destination
import com.valenting.pokegotools.settings.UiLanguage
import com.valenting.pokegotools.settings.UiSettings
import com.valenting.pokegotools.settings.UiTheme
import com.valenting.pokegotools.ui.namegiver.NameGiverScreen
import com.valenting.pokegotools.ui.theme.PokegoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NameGiverScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun selectingInputsUpdatesResultAndChangingVariantResetsAllInputs() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val data = CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true)
        val draft = mutableStateOf(NameGiverDraft())
        composeRule.setContent {
            AppStrings(UiLanguage.ENGLISH) {
                PokegoTheme(false) { NameGiverScreen(DatabaseState.Ready(data), draft.value, true) { draft.value = it } }
            }
        }
        fun input(tag: String) = composeRule.onNodeWithTag(tag).performScrollTo()
        composeRule.onNodeWithTag("ng-copy").assertIsNotEnabled()
        input("ng-fast").assertIsNotEnabled()
        input("ng-charged").assertIsNotEnabled()
        fun selectPokemon(key: String) {
            input("ng-search").performClick()
            composeRule.onNodeWithTag("ng-search").performTextReplacement("99001")
            composeRule.onNodeWithTag("ng-pokemon-results").performScrollToNode(hasTestTag("ng-pokemon-$key"))
            composeRule.onNodeWithTag("ng-pokemon-$key").performScrollTo().performClick()
        }
        selectPokemon("form:TEST_A")
        // Choosing a Pokémon starts the first missing IV picker. All following
        // confirmations advance automatically, without reopening filled fields.
        for (value in listOf(15, 14, 13)) {
            composeRule.onNodeWithTag("ng-iv-$value").performClick()
        }
        composeRule.onNodeWithTag("ng-move-TEST_FAST").performClick()
        composeRule.onNodeWithTag("ng-move-TEST_CHARGED").performClick()
        composeRule.onNodeWithTag("ng-nickname").assertTextEquals("115⓯⑭⑬128⑤⑥⓪")
        composeRule.onNodeWithTag("ng-copy").assertIsEnabled()
        val panelBounds = composeRule.onNodeWithTag("ng-result-panel").fetchSemanticsNode().boundsInRoot
        val nicknameBounds = composeRule.onNodeWithTag("ng-nickname").fetchSemanticsNode().boundsInRoot
        val copyBounds = composeRule.onNodeWithTag("ng-copy").fetchSemanticsNode().boundsInRoot
        // Preserve the original side-by-side row. The nickname is centered
        // as far as the available space permits, without covering Copy.
        val expectedCenter = minOf(panelBounds.center.x, copyBounds.left - nicknameBounds.width / 2f)
        assertEquals(expectedCenter, nicknameBounds.center.x, 2f)
        assertEquals(copyBounds.center.y, nicknameBounds.center.y, 2f)
        org.junit.Assert.assertTrue(nicknameBounds.right <= copyBounds.left + 2f)
        // Reopening either picker highlights the stored choice; choosing it again
        // must not change the result or reopen an already complete field.
        input("ng-fast").performClick()
        composeRule.onNodeWithTag("ng-move-TEST_FAST").assertIsSelected().performClick()
        input("ng-charged").performClick()
        composeRule.onNodeWithTag("ng-move-TEST_CHARGED").assertIsSelected().performClick()
        composeRule.onNodeWithTag("ng-nickname").assertTextEquals("115⓯⑭⑬128⑤⑥⓪")
        input("ng-search").assertTextContains("99001")
        input("ng-shadow").performClick()
        composeRule.runOnIdle { assertEquals(true, draft.value.shadow) }
        // The identical TEST_A_FORM is intentionally grouped with TEST_A.
        // Selecting a different combat identity now resets all required inputs
        // and Shadow, and starts the sequence again at Attack IV.
        selectPokemon("temporary:TEST_TEMP_INSTANCE")
        composeRule.onNodeWithTag("ng-iv-15").assertIsDisplayed()
        composeRule.onNodeWithTag("ng-move-TEST_FAST").assertDoesNotExist()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithTag("ng-copy").assertIsNotEnabled()
        composeRule.onNodeWithTag("ng-nickname").assertTextEquals("—")
        composeRule.runOnIdle {
            assertEquals(NameGiverDraft(pokemonKey = "temporary:TEST_TEMP_INSTANCE", pokemonQuery = "99001"), draft.value)
        }
    }

    @Test fun ivPickerPlacesZeroAboveThreeRowsOfFive() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val data = CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true)
        val draft = mutableStateOf(NameGiverDraft())
        composeRule.setContent {
            AppStrings(UiLanguage.ENGLISH) {
                PokegoTheme(false) { NameGiverScreen(DatabaseState.Ready(data), draft.value, true) { draft.value = it } }
            }
        }
        composeRule.onNodeWithTag("ng-iv-attack").performScrollTo().performClick()
        val bounds = (0..15).map { number ->
            composeRule.onNodeWithTag("ng-iv-$number").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertEquals(bounds[3].center.x, bounds[0].center.x, 2f)
        org.junit.Assert.assertTrue(bounds[0].center.y < bounds[1].center.y)
        for (row in 0..2) {
            val start = 1 + row * 5
            for (column in 0..4) {
                val item = bounds[start + column]
                assertEquals(bounds[start].center.y, item.center.y, 2f)
                assertEquals(bounds[1 + column].center.x, item.center.x, 2f)
                assertEquals(bounds[0].width, item.width, 2f)
                if (column > 0) org.junit.Assert.assertTrue(bounds[start + column - 1].center.x < item.center.x)
            }
            if (row > 0) org.junit.Assert.assertTrue(bounds[start - 5].center.y < bounds[start].center.y)
        }
        composeRule.onNodeWithTag("ng-iv-0").performClick()
        composeRule.runOnIdle { assertEquals(0, draft.value.attackIv ?: -1) }
        // The next missing IV picker opens automatically, as before.
        composeRule.onNode(hasText("Defense") and hasAnyAncestor(isDialog())).assertIsDisplayed()
    }

    @Test fun queryPersistsAcrossScreenVisitsAndClearResetsIt() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val data = CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true)
        val draft = mutableStateOf(NameGiverDraft())
        val shown = mutableStateOf(true)
        composeRule.setContent {
            AppStrings(UiLanguage.ENGLISH) {
                PokegoTheme(false) {
                    if (shown.value) NameGiverScreen(DatabaseState.Ready(data), draft.value, true) { draft.value = it }
                }
            }
        }
        composeRule.onNodeWithTag("ng-search").performScrollTo().performClick().performTextInput("ecoeur")
        composeRule.onNodeWithTag("ng-pokemon-results").assertExists()
        composeRule.runOnIdle { shown.value = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { shown.value = true }
        composeRule.onNodeWithTag("ng-search").assertTextContains("ecoeur")
        composeRule.onNodeWithTag("ng-pokemon-results").assertDoesNotExist()
        composeRule.onNodeWithTag("ng-clear").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(NameGiverDraft(), draft.value) }
    }

    @Test fun editingTheQueryReturnsToFirstResultAndOutsideTapDismissesSearch() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val data = CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true)
        val draft = mutableStateOf(NameGiverDraft())
        composeRule.setContent {
            AppStrings(UiLanguage.ENGLISH) {
                PokegoTheme(false) { NameGiverScreen(DatabaseState.Ready(data), draft.value, true) { draft.value = it } }
            }
        }
        val search = composeRule.onNodeWithTag("ng-search")
        search.performScrollTo().performClick().performTextReplacement("ecoeur")
        val results = composeRule.onNodeWithTag("ng-pokemon-results")
        results.performScrollToNode(hasTestTag("ng-pokemon-form:TEST_B"))
        // Both queries match the same family. Changing the query still resets
        // the list, rather than preserving the previously visible family member.
        search.performTextReplacement("99001")
        composeRule.onNodeWithTag("ng-pokemon-form:TEST_A").assertIsDisplayed()
        search.assertIsFocused()
        // Inject an actual touch so the non-consuming outside-tap observer runs.
        composeRule.onNodeWithTag("ng-nickname").performTouchInput { click() }
        search.assertIsNotFocused().assertTextContains("99001")
        results.assertDoesNotExist()
        composeRule.runOnIdle { assertEquals("99001", draft.value.pokemonQuery) }
    }

    @Test fun openOverflowSurvivesCatalogBecomingReady() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val data = CatalogLoader.load({ path -> assets.open("catalog-fixture/${packagedAssetPath(path)}") }, true)
        val state = mutableStateOf<DatabaseState>(DatabaseState.Loading)
        val draft = mutableStateOf(NameGiverDraft())
        val settings = UiSettings(UiLanguage.ENGLISH, UiTheme.LIGHT)
        var returnedHome = false
        composeRule.setContent {
            AppStrings(settings.language) {
                PokegoTheme(false) {
                    NameGiverScreen(state.value, draft.value, true, header = {
                        ScreenBar(destination = Destination.NAME_GIVER, active = true,
                            settings = settings, loading = state.value == DatabaseState.Loading,
                            databaseReady = state.value is DatabaseState.Ready,
                            onBack = {}, onHome = { returnedHome = true }, onTheme = {},
                            onLanguage = {}, onDatabaseInfo = {})
                    }) { draft.value = it }
                }
            }
        }
        composeRule.onNodeWithTag("ng-search").assertDoesNotExist()
        composeRule.onNodeWithTag("overflow-menu").performClick()
        composeRule.onNodeWithTag("return-home").assertIsDisplayed()
        // Force the transition that previously replaced the whole toolbar.
        composeRule.runOnIdle { state.value = DatabaseState.Ready(data) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("return-home").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(true, returnedHome) }
        composeRule.onNodeWithTag("ng-search").assertExists()
    }

    @Test fun loadingLogoOpensOnlyAfterSuccessfulLoading() {
        val state = mutableStateOf(0)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent { AppStrings(UiLanguage.ENGLISH) { DatabaseLoadingLogo(state.value == 0, state.value == 1) } }
            composeRule.mainClock.advanceTimeBy(32)
            composeRule.onNodeWithTag("database-logo-closed").assertExists()
            composeRule.runOnIdle { state.value = 1 }
            composeRule.mainClock.advanceTimeBy(96)
            composeRule.onNodeWithTag("database-logo-open").assertExists()
            // The original light burst has finished, but the ball must still
            // be visible for the second half of its doubled display duration.
            composeRule.mainClock.advanceTimeBy(800)
            composeRule.onNodeWithTag("database-logo-open").assertExists()
            composeRule.mainClock.advanceTimeBy(700)
            composeRule.onNodeWithTag("database-loading-indicator").assertDoesNotExist()
            composeRule.runOnIdle { state.value = 0 }
            composeRule.mainClock.advanceTimeBy(64)
            composeRule.onNodeWithTag("database-logo-closed").assertExists()
            composeRule.runOnIdle { state.value = 2 }
            composeRule.mainClock.advanceTimeBy(64)
            composeRule.onNodeWithTag("database-loading-indicator").assertDoesNotExist()
        } finally { composeRule.mainClock.autoAdvance = true }
    }
}
