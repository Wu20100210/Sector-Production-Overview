package main

import arc.Core
import arc.Events
import arc.util.Log
import mindustry.game.EventType.Trigger

/**
 * Keeps the device screen awake while the game is running.
 *
 * Android window flags have to be changed on the Android UI thread, not on the game/render
 * thread. The update is therefore posted through Activity.runOnUiThread, and both the window
 * flag and the decor view's keep-screen-on property are set as fallbacks.
 *
 * Desktop uses a tiny periodic mouse movement through java.awt.Robot, reached by reflection so
 * the Android dex never has to resolve desktop-only AWT classes.
 */
object SectorProductionScreenWake{

    /** android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON */
    private const val keepScreenOnFlag = 0x00000080
    /** Desktop nudge interval: 30 seconds, well below usual display idle timeouts. */
    private const val desktopNudgeNanos = 30_000_000_000L
    /** Delay before retrying an Android window update that could not be posted yet. */
    private const val androidRetryNanos = 2_000_000_000L

    private var installed = false
    @Volatile private var androidApplied: Boolean? = null
    @Volatile private var androidRetryAt = 0L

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

        if(Core.app.isAndroid()){
            val now = System.nanoTime()
            if(enabled != androidApplied && now >= androidRetryAt){
                if(applyAndroidFlag(enabled)){
                    androidApplied = enabled
                }else{
                    androidRetryAt = now + androidRetryNanos
                }
            }
        }else if(enabled && Core.app.isDesktop()){
            nudgeDesktop()
        }
    }

    /**
     * Posts the flag change to the Android UI thread.
     * @return true when the update was successfully dispatched.
     */
    private fun applyAndroidFlag(enabled: Boolean): Boolean{
        val activity = androidActivity() ?: return false
        val runnable = Runnable {
            try{
                setAndroidFlagNow(activity, enabled)
            }catch(t: Throwable){
                Log.warn("Could not change Android keep-screen-on state: @", t.toString())
                androidApplied = null
                androidRetryAt = System.nanoTime() + androidRetryNanos
            }
        }

        return try{
            //Activity.runOnUiThread is public and is the only correct thread for window flags.
            val activityClass = Class.forName("android.app.Activity")
            activityClass.getMethod("runOnUiThread", Runnable::class.java).invoke(activity, runnable)
            true
        }catch(_: Throwable){
            //Fallback for unusual Android backends: try direct invocation, then report failure.
            try{
                runnable.run()
                true
            }catch(_: Throwable){
                false
            }
        }
    }

    private fun androidActivity(): Any?{
        val app = Core.app

        try{
            val activityClass = Class.forName("android.app.Activity")
            if(activityClass.isInstance(app)){
                return app
            }
        }catch(_: Throwable){
        }

        try{
            return app.javaClass.getMethod("getActivity").invoke(app)
        }catch(_: Throwable){
            return null
        }
    }

    private fun setAndroidFlagNow(activity: Any, enabled: Boolean){
        val window = try{
            Class.forName("android.app.Activity").getMethod("getWindow").invoke(activity)
        }catch(_: Throwable){
            activity.javaClass.getMethod("getWindow").invoke(activity)
        } ?: return

        //Use the public framework class, not the package-private PhoneWindow implementation.
        val windowClass = Class.forName("android.view.Window")
        val flagMethod = windowClass.getMethod(
            if(enabled) "addFlags" else "clearFlags",
            Int::class.javaPrimitiveType
        )
        flagMethod.invoke(window, keepScreenOnFlag)

        //Second layer: the decor view itself can keep the screen on.
        try{
            val decor = windowClass.getMethod("getDecorView").invoke(window) ?: return
            val viewClass = Class.forName("android.view.View")
            viewClass.getMethod("setKeepScreenOn", Boolean::class.javaPrimitiveType).invoke(decor, enabled)
        }catch(_: Throwable){
            //window flag is normally enough; ignore decor-view failures
        }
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
