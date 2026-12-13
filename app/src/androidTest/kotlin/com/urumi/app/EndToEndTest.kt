package com.urumi.app

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.urumi.app.models.ModelState
import com.urumi.core.chat.Role
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a real Android system with the real model: download, verify, load, answer, delete. */
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    @Test fun downloadLoadChatAndDelete() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as UrumiApp
        ActivityScenario.launch(MainActivity::class.java).use {
            runBlocking {
                val manager = app.modelManager
                withTimeout(60_000) { manager.state.first { it !is ModelState.Starting } }
                if (manager.state.value !is ModelState.Ready) withTimeout(600_000) { manager.download() }
                val ready = withTimeout(60_000) { manager.state.first { it !is ModelState.Starting } }
                assertTrue("Model state: $ready", ready is ModelState.Ready)

                instrumentation.runOnMainSync { app.chat.send("What color is a clear daytime sky? Answer in one word.") }
                val done = withTimeout(300_000) { app.chat.state.first { !it.busy && (it.current.messages.size >= 2 || it.error != null) } }
                assertNull(done.error)
                val reply = done.current.messages.last()
                assertEquals(Role.ASSISTANT, reply.role)
                println("URUMI_REPLY: ${reply.text} (${reply.tokensPerSecond} tokens/s)")
                android.util.Log.i("URUMI_TEST", "reply=${reply.text} speed=${reply.tokensPerSecond}")
                assertTrue(reply.text.isNotBlank())

                instrumentation.runOnMainSync { manager.deleteModel() }
                withTimeout(30_000) { manager.state.first { it is ModelState.Missing } }
            }
        }
    }
}
