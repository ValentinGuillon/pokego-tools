package com.valenting.pokegotools

import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.valenting.pokegotools.navigation.Destination
import com.valenting.pokegotools.settings.SettingsStore
import com.valenting.pokegotools.settings.UiLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoundationTest {
    @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

    @Test fun applicationIdAndLauncher() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.valenting.pokegotools", context.packageName)
        composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
    }

    @Test fun allFiveToolsOpenAndReturnHome() {
        for (tool in Destination.tools) {
            composeRule.onNodeWithTag("open-${tool.key}").performScrollTo().performClick()
            composeRule.onNodeWithTag("screen-${tool.key}").assertIsDisplayed()
            menuItem("return-home")
            composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun backReturnsHome() {
        composeRule.onNodeWithTag("open-name-giver").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
    }

    @Test fun toolbarBackReturnsHome() {
        composeRule.onNodeWithTag("open-type-relations").performScrollTo().performClick()
        composeRule.onNodeWithTag("navigate-back").performClick()
        composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
    }

    @Test fun navigationSlidesOverStationaryPageInBothDirections() {
        fun page(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()

        for (returnFromMenu in listOf(false, true)) {
            composeRule.onNodeWithTag("open-name-giver").performScrollTo()
            val home = page("page-home")
            val homeX = home.positionInRoot.x
            val width = home.size.width.toFloat()

            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.onNodeWithTag("open-name-giver").performClick()
                composeRule.mainClock.advanceTimeBy(128L)
                assertEquals(homeX, page("page-home").positionInRoot.x, 1f)
                val enteringX = page("page-name-giver").positionInRoot.x - homeX
                assertTrue("Tool must slide over Home from the right: $enteringX", enteringX > 0f && enteringX < width)
                composeRule.mainClock.advanceTimeBy(400L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
            assertEquals(homeX, page("page-name-giver").positionInRoot.x, 1f)

            if (returnFromMenu) {
                composeRule.onNodeWithTag("overflow-menu").performClick()
                composeRule.onNodeWithTag("return-home").assertIsDisplayed()
            }
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.onNodeWithTag(if (returnFromMenu) "return-home" else "navigate-back").performClick()
                composeRule.mainClock.advanceTimeBy(128L)
                assertEquals(homeX, page("page-home").positionInRoot.x, 1f)
                val exitingX = page("page-name-giver").positionInRoot.x - homeX
                assertTrue("Tool must slide away to the right: $exitingX", exitingX > 0f && exitingX < width)
                composeRule.mainClock.advanceTimeBy(400L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun logoOpensOnThirdTapAndResetsAfterBack() {
        fun logo() = composeRule.onNodeWithTag("screen-home").performScrollTo()
        fun closed() = composeRule.onNodeWithTag("home-logo-closed", useUnmergedTree = true)
        fun opened() = composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true)

        logo().assertIsDisplayed()
        closed().assertIsDisplayed()
        repeat(2) {
            logo().performClick()
            closed().assertIsDisplayed()
            opened().assertDoesNotExist()
        }
        logo().performClick()
        opened().assertIsDisplayed()
        closed().assertDoesNotExist()

        composeRule.onNodeWithTag("open-name-giver").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        logo().assertIsDisplayed()
        closed().assertIsDisplayed()
        opened().assertDoesNotExist()
        // The previous three taps must not survive the navigation.
        logo().performClick()
        closed().assertIsDisplayed()
        opened().assertDoesNotExist()
    }

    @Test fun partialLogoTapCountResetsAfterReturnHome() {
        fun logo() = composeRule.onNodeWithTag("screen-home").performScrollTo()
        repeat(2) { logo().performClick() }
        composeRule.onNodeWithTag("home-logo-closed", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("open-pokemon-library").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen-pokemon-library").assertIsDisplayed()
        menuItem("return-home")
        repeat(2) {
            logo().performClick()
            composeRule.onNodeWithTag("home-logo-closed", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true).assertDoesNotExist()
        }
        logo().performClick()
        composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun openingLogoEmitsTemporaryLightBurst() {
        fun logo() = composeRule.onNodeWithTag("screen-home").performScrollTo()
        fun burst() = composeRule.onNodeWithTag("home-logo-burst", useUnmergedTree = true)
        repeat(2) {
            logo().performClick()
            burst().assertDoesNotExist()
        }
        val logoNode = logo()
        composeRule.mainClock.autoAdvance = false
        try {
            logoNode.performClick()
            composeRule.mainClock.advanceTimeBy(416L)
            composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true).assertExists()
            burst().assertExists()
            composeRule.mainClock.advanceTimeBy(800L)
            burst().assertDoesNotExist()
            composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true).assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun logoStaysOpenUntilCoveredAndReturnsClosed() {
        fun logo() = composeRule.onNodeWithTag("screen-home").performScrollTo()
        fun opened() = composeRule.onNodeWithTag("home-logo-open", useUnmergedTree = true)
        fun closed() = composeRule.onNodeWithTag("home-logo-closed", useUnmergedTree = true)

        for (returnFromMenu in listOf(false, true)) {
            repeat(3) { logo().performClick() }
            opened().assertIsDisplayed()
            val tool = composeRule.onNodeWithTag("open-name-giver").performScrollTo()
            composeRule.mainClock.autoAdvance = false
            try {
                tool.performClick()
                // Home is still composed and partially visible during this slide.
                composeRule.mainClock.advanceTimeBy(96L)
                opened().assertExists()
                closed().assertDoesNotExist()
                composeRule.mainClock.advanceTimeBy(64L)
                opened().assertExists()
                closed().assertDoesNotExist()
                composeRule.mainClock.advanceTimeBy(400L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
            if (returnFromMenu) {
                composeRule.onNodeWithTag("overflow-menu").performClick()
                composeRule.onNodeWithTag("return-home").assertIsDisplayed()
            }
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.onNodeWithTag(if (returnFromMenu) "return-home" else "navigate-back").performClick()
                composeRule.mainClock.advanceTimeBy(128L)
                closed().assertExists()
                opened().assertDoesNotExist()
                composeRule.mainClock.advanceTimeBy(400L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            logo().assertIsDisplayed()
            closed().assertIsDisplayed()
        }
    }

    @Test fun databaseInformationOpensAndCloses() {
        menuItem("database-info")
        composeRule.onNodeWithTag("database-info-title").assertIsDisplayed()
        composeRule.onNodeWithTag("close-database-info").performClick()
        composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
    }

    @Test fun settingsAreOnlyAccessibleFromHome() {
        composeRule.onNodeWithTag("overflow-menu").performClick()
        composeRule.onNodeWithTag("toggle-theme").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle-language").assertIsDisplayed()
        composeRule.onNodeWithTag("database-info").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("close-database-info").performClick()

        for (tool in Destination.tools) {
            composeRule.onNodeWithTag("open-${tool.key}").performScrollTo().performClick()
            composeRule.onNodeWithTag("screen-${tool.key}").assertIsDisplayed()
            composeRule.onNodeWithTag("overflow-menu").performClick()
            composeRule.onNodeWithTag("toggle-theme").assertDoesNotExist()
            composeRule.onNodeWithTag("toggle-language").assertDoesNotExist()
            composeRule.onNodeWithTag("database-info").assertDoesNotExist()
            composeRule.onNodeWithTag("return-home").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun returnHomeDoesNotFlashEitherOverflowMenu() {
        composeRule.onNodeWithTag("open-name-giver").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
        composeRule.onNodeWithTag("overflow-menu").performClick()
        composeRule.onNodeWithTag("return-home").assertIsDisplayed()
        composeRule.waitForIdle()

        // Inspect intermediate animation frames, not only the settled screen.
        // Invoke the popup's click action synchronously before stepping the
        // animation clock. Ordinary touchscreen navigation is covered by
        // allFiveToolsOpenAndReturnHome and the other navigation tests.
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithTag("return-home")
                .performSemanticsAction(SemanticsActions.OnClick) { click ->
                    assertTrue("Return to Home action must be handled", click())
                }
            for (step in listOf(48L, 64L, 64L, 64L, 160L)) {
                composeRule.mainClock.advanceTimeBy(step)
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("toggle-theme").assertDoesNotExist()
                composeRule.onNodeWithTag("toggle-language").assertDoesNotExist()
                composeRule.onNodeWithTag("database-info").assertDoesNotExist()
                composeRule.onNodeWithTag("return-home").assertDoesNotExist()
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("page-name-giver").assertDoesNotExist()
        composeRule.onNodeWithTag("page-home").assertIsDisplayed()
        composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        menuItem("database-info")
        composeRule.onNodeWithTag("database-info-title").assertIsDisplayed()
        composeRule.onNodeWithTag("close-database-info").performClick()
    }

    @Test fun homeButtonsShareSizeInBothLanguages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SettingsStore.from(context)
        val defaults = SettingsStore.defaults(context.resources.configuration)
        val original = store.read(defaults)
        try {
            fun buttonSizes() = Destination.tools.map { tool ->
                composeRule.onNodeWithTag("open-${tool.key}").performScrollTo()
                    .assertIsDisplayed().fetchSemanticsNode().size
            }
            val first = buttonSizes()
            assertEquals(1, first.distinct().size)
            menuItem("toggle-language")
            val second = buttonSizes()
            assertEquals(1, second.distinct().size)
            assertEquals(first.first().width, second.first().width)
        } finally {
            store.write(original)
        }
    }

    @Test fun navigationBarContrastOverlayIsDisabled() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            composeRule.runOnIdle {
                assertFalse(composeRule.activity.window.isNavigationBarContrastEnforced)
            }
        }
    }

    @Test fun languageAndThemePersistThroughRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SettingsStore.from(context)
        val defaults = SettingsStore.defaults(context.resources.configuration)
        val original = store.read(defaults)
        try {
            menuItem("toggle-language")
            menuItem("toggle-theme")
            composeRule.waitForIdle()
            val expected = original.copy(language = original.language.other(), theme = original.theme.other())
            assertEquals(expected, store.read(defaults))
            val nameGiver = if (expected.language == UiLanguage.FRENCH) "Générateur de noms" else "Name Giver"
            composeRule.onNodeWithTag("open-name-giver").assertTextEquals(nameGiver)
            composeRule.onNodeWithTag("open-name-giver").performScrollTo().performClick()
            composeRule.onNodeWithTag("screen-name-giver").assertIsDisplayed()
            composeRule.activityRule.scenario.recreate()
            composeRule.onNodeWithTag("screen-name-giver").assertTextEquals(nameGiver)
            assertEquals(expected, store.read(defaults))
            menuItem("return-home")
            composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        } finally {
            // Do not leave a different language/theme on the developer's phone.
            store.write(original)
        }
    }

    private fun menuItem(tag: String) {
        composeRule.onNodeWithTag("overflow-menu").performClick()
        composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
    }
}
