package main

import arc.Core
import arc.Events
import arc.util.Log
import mindustry.game.EventType.Trigger

/**
 * Keeps the device screen awake while the game is running.
 *
 * Android is handled through the activity window's FLAG_KEEP_SCREEN_ON flag. Desktop uses a
 * tiny periodic mouse movement through java.awt.Robot, reached by reflection so the Android
 * dex never has to resolve desktop-only AWT classes.
 */
object SectorProductionScreenWake{

    /** android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON */
    private const val keepScreenOnFlag = 0x00000080
    /** Desktop nudge interval: 30 seconds, well below usual display idle timeouts. */
    private const val desktopNudgeNanos = 30_000_000_000L

    private var installed = false
    private var lastEnabled: Boolean? = null
    private var desktopRobot: Any? = null
    private var desktopRobotUnavailable = false
    private var lastDesktopNudge = 0L

    fun install(){
        if(installed) return
        installed = true

        Events.run(Trigger.update, Runnable { update() })
    }

    private fun update(){
        val enabled = SectorProductionSettings.keepAwake()

        if(enabled != lastEnabled){
            lastEnabled = enabled
            if(Core.app.isAndroid()){
                applyAndroidFlag(enabled)
            }
        }

        if(enabled && Core.app.isDesktop()){
            nudgeDesktop()
        }
    }

    /** Adds or clears FLAG_KEEP_SCREEN_ON on the Android activity window. */
    private fun applyAndroidFlag(enabled: Boolean){
        try{
            val window = androidWindow() ?: return
            val method = window.javaClass.getMethod(
                if(enabled) "addFlags" else "clearFlags",
                Int::class.javaPrimitiveType
            )
            method.invoke(window, keepScreenOnFlag)
        }catch(t: Throwable){
            Log.warn("Could not change Android keep-screen-on flag: @", t.toString())
        }
    }

    private fun androidWindow(): Any?{
        val app = Core.app

        try{
            return app.javaClass.getMethod("getWindow").invoke(app)
        }catch(_: Throwable){
            //fall through to the activity lookup
        }

        try{
            val activity = app.javaClass.getMethod("getActivity").invoke(app)
            if(activity != null){
                return activity.javaClass.getMethod("getWindow").invoke(activity)
            }
        }catch(_: Throwable){
        }

        return null
    }

    /** Periodically moves the mouse by one pixel and back to reset desktop idle timers. */
    private fun nudgeDesktop(){
        val now = System.nanoTime()
        if(now - lastDesktopNudge < desktopNudgeNanos) return
        lastDesktopNudge = now

        if(desktopRobotUnavailable) return

        try{
            val robot = desktopRobot ?: Class.forName("java.awt.Robot")
                .getConstructor()
                .newInstance()
                .also { desktopRobot = it }

            val mouseInfo = Class.forName("java.awt.MouseInfo")
            val pointer = mouseInfo.getMethod("getPointerInfo").invoke(null) ?: return
            val location = pointer.javaClass.getMethod("getLocation").invoke(pointer) ?: return
            val x = location.javaClass.getField("x").getInt(location)
            val y = location.javaClass.getField("y").getInt(location)

            val move = robot.javaClass.getMethod(
                "mouseMove",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            move.invoke(robot, x + 1, y)
            move.invoke(robot, x, y)
        }catch(_: Throwable){
            //AWT may be unavailable (headless server, restricted desktop); do not retry constantly
            desktopRobot = null
            desktopRobotUnavailable = true
        }
    }
}
