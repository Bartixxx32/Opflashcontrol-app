package com.bartixxx.opflashcontrol

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.spy
import org.mockito.kotlin.verify

class LedControllerTest {

    private lateinit var ledController: LedController
    private val mockContext: Context = mock()
    private lateinit var mockedLog: org.mockito.MockedStatic<android.util.Log>

    @Before
    fun setUp() {
        mockedLog = org.mockito.Mockito.mockStatic(android.util.Log::class.java)

        // The paths live in a global object, so make them deterministic for
        // every test (LedPathUtilTest mutates them as well).
        resetLedPaths()

        ledController = spy(LedController(mockContext))
        // Stub the executeRootCommands method to do nothing
        doNothing().`when`(ledController).executeRootCommands(any(), any())
    }

    @After
    fun tearDown() {
        resetLedPaths()
        mockedLog.close()
    }

    private fun resetLedPaths() {
        LedPaths.WHITE_LED_PATH = "/sys/class/leds/led:torch_0/brightness"
        LedPaths.YELLOW_LED_PATH = "/sys/class/leds/led:torch_1/brightness"
        LedPaths.WHITE2_LED_PATH = "/sys/class/leds/led:torch_2/brightness"
        LedPaths.YELLOW2_LED_PATH = "/sys/class/leds/led:torch_3/brightness"
        LedPaths.FLASH_WHITE_LED_PATH = "/sys/class/leds/led:flash_0/brightness"
        LedPaths.FLASH_YELLOW_LED_PATH = "/sys/class/leds/led:flash_1/brightness"
        LedPaths.FLASH_WHITE2_LED_PATH = "/sys/class/leds/led:flash_2/brightness"
        LedPaths.FLASH_YELLOW2_LED_PATH = "/sys/class/leds/led:flash_3/brightness"
        LedPaths.TOGGLE_PATHS = listOf("/sys/class/leds/led:switch_2/brightness")
    }

    private fun expectedWrite(path: String, value: Int): String =
        "[ ! -e $path ] || echo $value > $path"

    private fun expectedPowerOff(path: String, fallbackTrigger: String): List<String> {
        val triggerFile = "${path.substringBeforeLast('/')}/trigger"
        return listOf(
            "if [ -e $path ]; then " +
                "t=\$(sed -n 's/.*\\[\\([^]]*\\)\\].*/\\1/p' $triggerFile 2>/dev/null || true); " +
                "echo 0 > $path; " +
                "if [ -n \"\$t\" ] && [ \"\$t\" != none ]; then echo \"\$t\" > $triggerFile; " +
                "elif grep -qw $fallbackTrigger $triggerFile 2>/dev/null; then echo $fallbackTrigger > $triggerFile; fi; " +
                "fi"
        )
    }

    @Test
    fun `controlLeds with action on generates correct commands`() {
        val whiteLedPath = "/sys/class/leds/white/brightness"
        val yellowLedPath = "/sys/class/leds/yellow/brightness"
        val togglePaths = listOf("/sys/class/leds/switch/brightness")

        ledController.controlLeds(
            action = "on",
            whiteLedPath = whiteLedPath,
            yellowLedPath = yellowLedPath,
            togglePaths = togglePaths,
            whiteBrightness = 100,
            yellowBrightness = 200,
            showToast = false
        )

        val expectedCommands = listOf(
            expectedWrite(whiteLedPath, 100),
            expectedWrite(yellowLedPath, 200),
            expectedWrite(togglePaths[0], 255)
        )

        verify(ledController).executeRootCommands(expectedCommands, false)
    }

    @Test
    fun `controlLeds with action off generates correct commands`() {
        val whiteLedPath = "/sys/class/leds/white/brightness"
        val yellowLedPath = "/sys/class/leds/yellow/brightness"
        val togglePaths = listOf("/sys/class/leds/switch/brightness")

        ledController.controlLeds(
            action = "off",
            whiteLedPath = whiteLedPath,
            yellowLedPath = yellowLedPath,
            togglePaths = togglePaths,
            whiteBrightness = 100,
            yellowBrightness = 200,
            showToast = false
        )

        val expectedCommands = listOf(
            expectedWrite(whiteLedPath, 80),
            expectedWrite(yellowLedPath, 80)
        ) + expectedPowerOff(togglePaths[0], "switch_trigger")

        verify(ledController).executeRootCommands(expectedCommands, false)
    }

    @Test
    fun `controlLeds with 0 brightness sanitizes to 1`() {
        val whiteLedPath = "/sys/class/leds/white/brightness"
        val yellowLedPath = "/sys/class/leds/yellow/brightness"
        val togglePaths = emptyList<String>()

        ledController.controlLeds(
            action = "on",
            whiteLedPath = whiteLedPath,
            yellowLedPath = yellowLedPath,
            togglePaths = togglePaths,
            whiteBrightness = 0,
            yellowBrightness = 0,
            showToast = false
        )

        val expectedCommands = listOf(
            expectedWrite(whiteLedPath, 1),
            expectedWrite(yellowLedPath, 1)
        )

        verify(ledController).executeRootCommands(expectedCommands, false)
    }

    @Test
    fun `cleanup on rooted device powers off all LEDs and restores camera triggers`() {
        val rootedController = spy(LedController(mockContext, isRootAvailable = true))
        doNothing().`when`(rootedController).executeRootCommands(any(), any())

        rootedController.cleanup()

        val expectedCommands =
            listOf(
                "/sys/class/leds/led:torch_0/brightness" to "torch0_trigger",
                "/sys/class/leds/led:torch_1/brightness" to "torch1_trigger",
                "/sys/class/leds/led:torch_2/brightness" to "torch2_trigger",
                "/sys/class/leds/led:torch_3/brightness" to "torch3_trigger",
                "/sys/class/leds/led:flash_0/brightness" to "flash0_trigger",
                "/sys/class/leds/led:flash_1/brightness" to "flash1_trigger",
                "/sys/class/leds/led:flash_2/brightness" to "flash2_trigger",
                "/sys/class/leds/led:flash_3/brightness" to "flash3_trigger",
                "/sys/class/leds/led:switch_2/brightness" to "switch2_trigger"
            ).flatMap { (path, trigger) -> expectedPowerOff(path, trigger) }

        verify(rootedController).executeRootCommands(expectedCommands, false)
    }

    @Test
    fun `buildCleanupCommands does not duplicate shared LED paths`() {
        // Single-LED devices map several logical LEDs to the same sysfs node.
        LedPaths.WHITE_LED_PATH = "/sys/class/leds/torch0/brightness"
        LedPaths.YELLOW_LED_PATH = "/sys/class/leds/torch0/brightness"
        LedPaths.WHITE2_LED_PATH = "/sys/class/leds/torch0/brightness"
        LedPaths.YELLOW2_LED_PATH = "/sys/class/leds/torch0/brightness"
        LedPaths.FLASH_WHITE_LED_PATH = "/sys/class/leds/flash0/brightness"
        LedPaths.FLASH_YELLOW_LED_PATH = "/sys/class/leds/flash0/brightness"
        LedPaths.FLASH_WHITE2_LED_PATH = "/sys/class/leds/flash0/brightness"
        LedPaths.FLASH_YELLOW2_LED_PATH = "/sys/class/leds/flash0/brightness"
        LedPaths.TOGGLE_PATHS = listOf("/sys/class/leds/switch0/brightness")

        val commands = LedController(mockContext, isRootAvailable = true).buildCleanupCommands()

        assertEquals(
            expectedPowerOff("/sys/class/leds/torch0/brightness", "torch0_trigger") +
                expectedPowerOff("/sys/class/leds/flash0/brightness", "flash0_trigger") +
                expectedPowerOff("/sys/class/leds/switch0/brightness", "switch0_trigger"),
            commands
        )
    }

    @Test
    fun `cleanup on non-rooted device turns off the CameraManager torch`() {
        val fallbackController = mock<FlashlightFallbackController>()
        val nonRootedController = spy(
            LedController(
                mockContext,
                isRootAvailable = false,
                fallbackController = fallbackController
            )
        )

        nonRootedController.cleanup()

        verify(fallbackController).turnOffTorch()
        verify(nonRootedController, never()).executeRootCommands(any(), any())
    }

    @Test
    fun `cleanup on non-rooted device without fallback does not touch root paths`() {
        val nonRootedController = spy(
            LedController(
                mockContext,
                isRootAvailable = false,
                fallbackController = null
            )
        )

        nonRootedController.cleanup()

        verify(nonRootedController, never()).executeRootCommands(any(), any())
    }
}
