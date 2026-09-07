package hr.bozmund.symbiote

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test for the Pi tab layout. Run on an emulator:
 *
 *   nix develop ~/android-dev-flake#android --command bash -c \
 *     'cd ~/symbiote-app && $HOME/gradle-8.9/bin/gradle :app:connectedDebugAndroidTest'
 *
 * The important regression: both Pi screens must receive the outer Scaffold's
 * content padding (the [modifier] argument). When a screen drops it, the chat
 * column gets the full window height and the composer collapses behind the
 * bottom tab bar — the assertIsDisplayed checks below catch exactly that.
 */
@RunWith(AndroidJUnit4::class)
class PiTabSmokeTest {

    // createAndroidComposeRule<MainActivity>: createComposeRule() would launch
    // the bare ui-test-manifest ComponentActivity (no setContent) instead.
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /**
     * On the software-rendered emulator the first Compose frame can land well
     * after the activity reaches STARTED; until the ComposeView is attached
     * there is no hierarchy to query and every fetch throws
     * IllegalStateException. Poll until the root exists.
     */
    private fun waitUntilComposed(timeoutMillis: Long = 30_000) {
        val start = System.currentTimeMillis()
        while (true) {
            try {
                rule.onRoot().fetchSemanticsNode()
                return
            } catch (e: IllegalStateException) {
                if (System.currentTimeMillis() - start > timeoutMillis) throw e
                Thread.sleep(250)
            }
        }
    }

    private fun clearAppPrefs() {
        // EncryptedSharedPreferences: clearing the backing store works because
        // the key/value wrappers are transparent.
        context.getSharedPreferences("symbiote-settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun piTabShowsUnconfiguredCardWithoutToken() {
        clearAppPrefs()
        // Test order is nondeterministic: if the other test ran first, the
        // SettingsStore singleton still holds the token in memory — clear it.
        SettingsStore.getInstance(context).setPiToken("")
        waitUntilComposed()

        rule.onNodeWithText("Pi").performClick()
        rule.onNodeWithText("Pi not configured").assertIsDisplayed()
    }

    @Test
    fun piTabChatLayoutStaysVisibleAboveTabBar() {
        clearAppPrefs()
        // Any token makes the Pi tab render the chat screen; the connection
        // itself may fail (bogus token) — the layout must render regardless.
        SettingsStore.getInstance(context).setPiToken("smoke-test-token")
        waitUntilComposed()

        rule.onNodeWithText("Pi").performClick()

        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodesWithContentDescription("Open sessions")
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Open sessions").assertIsDisplayed()
        // The composer row: mic, input field and send button must all be on
        // screen (not clipped behind the Work|Pi tab bar).
        rule.onNodeWithContentDescription("Record voice").assertIsDisplayed()
        rule.onNodeWithText(" Send").assertIsDisplayed()
    }
}
