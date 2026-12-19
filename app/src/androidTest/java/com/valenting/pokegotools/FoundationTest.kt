package com.valenting.pokegotools

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.valenting.pokegotools.navigation.Destination
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoundationTest {
    @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

    @Test fun applicationIdAndLauncher() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.valenting.pokegotools", context.packageName)
        composeRule.onNodeWithTag("screen-home").assertIsDisplayed()
    }

    @Test fun allFiveToolsOpenAndReturnHome() {
        for (tool in Destination.tools) {
            composeRule.onNodeWithTag("open-${tool.key}").performScrollTo().performClick()
            composeRule.onNodeWithTag("screen-${tool.key}").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("return-home").performScrollTo().performClick()
            composeRule.onNodeWithTag("screen-home").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun backReturnsHome() {
        composeRule.onNodeWithTag("open-name-giver")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("screen-name-giver")
            .assertIsDisplayed()

        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }

        composeRule.onNodeWithTag("screen-home")
            .assertIsDisplayed()
    }
}
