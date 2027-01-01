package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskBridgeParserTest {
    @Test
    fun parsesAndroid12To16RootTaskListAndFiltersDisplay() {
        val sample = """
            RootTask id=12 bounds=[0,0][1920,1200] displayId=0 userId=0
              taskId=12: com.termux/com.termux.app.TermuxActivity bounds=[100,80][1300,900] visible=true mode=freeform
              taskId=14: org.mozilla.firefox/org.mozilla.fenix.App bounds=[0,0][1920,1200] visible=false
            RootTask id=20 bounds=[0,0][1080,2400] displayId=2 userId=0
              taskId=20: com.android.settings/com.android.settings.Settings bounds=[0,0][1080,2400] visible=true
        """.trimIndent()

        val tasks = TaskBridge.parseStackListTasks(sample, targetDisplayId = 0)
        assertEquals(2, tasks.size)
        assertEquals(12, tasks[0].taskId)
        assertEquals("com.termux", tasks[0].packageName)
        assertEquals(TaskBridge.WINDOWING_MODE_FREEFORM, tasks[0].windowingMode)
        assertTrue(tasks[0].visible)
        assertTrue(tasks[0].focused)

        assertEquals(14, tasks[1].taskId)
        assertEquals("org.mozilla.firefox", tasks[1].packageName)
        assertFalse(tasks[1].visible)
    }

    @Test
    fun parsesAndroid10To11LegacyStackListFormat() {
        val sample = """
            Stack id=5 bounds=[0,0][1920,1080] displayId=0 userId=0
              taskId=5: com.android.chrome/com.google.android.apps.chrome.Main bounds=[0,0][1920,1080] visible=true
        """.trimIndent()

        val tasks = TaskBridge.parseStackListTasks(sample, targetDisplayId = 0)
        assertEquals(1, tasks.size)
        assertEquals(5, tasks[0].taskId)
        assertEquals("com.android.chrome", tasks[0].packageName)
        assertEquals(TaskBridge.WINDOWING_MODE_FULLSCREEN, tasks[0].windowingMode)
    }

    @Test
    fun classifiesHomeAndFreeformFromRootTaskConfigurationLine() {
        val sample = """
            RootTask id=1 bounds=[0,0][1920,1200] displayId=0 userId=0
             configuration={1.15 winConfig={ mBounds=Rect(0, 0 - 1920, 1200) mWindowingMode=fullscreen mActivityType=home }}
              taskId=2956: com.sec.android.app.launcher/com.sec.android.app.launcher.activities.LauncherActivity bounds=[0,0][1920,1200] userId=0 visible=false
            RootTask id=9 bounds=[0,0][1920,1200] displayId=0 userId=0
             configuration={1.15 winConfig={ mBounds=Rect(100, 100 - 1100, 800) mWindowingMode=freeform mActivityType=standard }}
              taskId=3001: com.termux/com.termux.app.TermuxActivity bounds=[100,100][1100,800] userId=0 visible=true
        """.trimIndent()

        val tasks = TaskBridge.parseStackListTasks(sample, targetDisplayId = 0)
        assertEquals(2, tasks.size)
        assertEquals("com.sec.android.app.launcher", tasks[0].packageName)
        assertEquals(TaskBridge.ACTIVITY_TYPE_HOME, tasks[0].activityType)
        assertEquals("com.termux", tasks[1].packageName)
        assertEquals(TaskBridge.ACTIVITY_TYPE_STANDARD, tasks[1].activityType)
        assertEquals(TaskBridge.WINDOWING_MODE_FREEFORM, tasks[1].windowingMode)
    }
}
