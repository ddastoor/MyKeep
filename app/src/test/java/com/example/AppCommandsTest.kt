package com.example

import com.example.ai.AiTools
import com.example.ui.AppCommand
import com.example.ui.AppCommands
import com.example.ui.CommandHost
import com.example.ui.NavSection
import com.example.ui.Routes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Search everywhere: the command list matches testdata/commands.json and covers every screen and menu entry. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppCommandsTest {
    private fun file(path: String) = listOf("../$path", path).map { File(it) }.first { it.exists() }
    private val json = JSONObject(file("testdata/commands.json").readText())
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    /** Records every call, so each command can be shown to do exactly one thing. */
    private class Recorder : CommandHost {
        val calls = mutableListOf<String>()
        override fun navigate(route: String) { calls += "navigate:$route" }
        override fun section(section: NavSection) { calls += "section:$section" }
        override fun newNote(type: String) { calls += "new:$type" }
        override fun sketch() { calls += "sketch" }
        override fun voice() { calls += "voice" }
        override fun camera() { calls += "camera" }
        override fun video() { calls += "video" }
        override fun pickImages() { calls += "images" }
        override fun webImages() { calls += "webImages" }
        override fun scan() { calls += "scan" }
        override fun photoText() { calls += "photoText" }
        override fun daily() { calls += "daily" }
        override fun journal() { calls += "journal" }
        override fun random() { calls += "random" }
        override fun floating() { calls += "floating" }
        override fun briefing() { calls += "briefing" }
        override fun sendClipboard() { calls += "clip" }
        override fun switcher(commandsOnly: Boolean) { calls += "switcher:$commandsOnly" }
        override fun shortcuts() { calls += "shortcuts" }
        override fun syncNow() { calls += "sync" }
        override fun openUrl(url: String) { calls += "url:$url" }
        override fun setSetting(name: String, value: String) { calls += "setting:$name=$value" }
        override fun askAi(prompt: String) { calls += "ai:$prompt" }
    }

    @Test
    fun `the command list is the same as testdata, for Android`() {
        val shared = json.getJSONArray("commands").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { o -> o.optJSONArray("platforms")?.strings()?.contains("android") ?: true }
            .map { o ->
                AppCommand(
                    o.getString("id"), o.getString("title"), o.getString("group"), o.getJSONArray("keywords").strings(),
                    o.optJSONObject("shortcut")?.optString("android")?.ifEmpty { null },
                )
            }
        assertEquals(shared, AppCommands.STATIC)
        assertEquals(json.getJSONArray("groups").strings(), AppCommands.GROUPS)
        val settings = json.getJSONObject("settings")
        assertEquals(AiTools.SETTINGS.keys.sorted(), settings.keys().asSequence().toList().sorted())
        AiTools.SETTINGS.forEach { (name, values) ->
            val o = settings.getJSONObject(name)
            val label = AppCommands.SETTING_LABELS.getValue(name)
            assertEquals(o.getString("title"), label.title)
            assertEquals(o.getJSONArray("keywords").strings(), label.keywords)
            assertEquals(values.sorted(), o.getJSONObject("values").keys().asSequence().toList().sorted())
            values.forEach { v -> assertEquals(o.getJSONObject("values").getString(v), label.values[v]) }
        }
    }

    @Test
    fun `every command runs and does exactly one thing, ids are unique`() {
        val all = AppCommands.ALL + AppCommands.aiCommands()
        assertEquals(all.size, all.map { it.id }.toSet().size)
        all.forEach { c ->
            val r = Recorder()
            assertTrue(c.id, AppCommands.run(c.id, r))
            assertEquals(c.id, 1, r.calls.size)
        }
        assertFalse(AppCommands.run("nope", Recorder()))
        assertFalse(AppCommands.run("setting.theme.purple", Recorder()))
    }

    @Test
    fun `every screen has a command`() {
        val r = Recorder()
        AppCommands.ALL.forEach { AppCommands.run(it.id, r) }
        val opened = r.calls.filter { it.startsWith("navigate:") }.map { it.removePrefix("navigate:").substringBefore('?') }.toSet()
        // Every screen in the nav graph, except the note editor and its capture screens.
        val screens = Routes::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { it.isAccessible = true; it.get(null) as String }
            .filter { !it.startsWith("action:") && '/' !in it && it != Routes.HOME }
            .map { it.substringBefore('?') }
        screens.forEach { assertTrue("Route \"$it\" needs a command in testdata/commands.json", it in opened) }
        NavSection.entries.forEach { assertTrue("Section $it needs a command", "section:$it" in r.calls) }
        // The screens the AI assistant can open, too.
        val ids = AppCommands.ALL.map { it.id }.toSet()
        AiTools.SCREENS.forEach { assertTrue("AI screen $it needs a command", "go_$it" in ids) }
    }

    @Test
    fun `every drawer, rail and capture entry can be found in the search bar`() {
        fun norm(s: String) = AppCommands.normalize(s).replace("…", "")
        val names = AppCommands.STATIC.flatMap { listOf(it.title) + it.keywords }.map(::norm).toSet()
        val labels = mutableSetOf<String>()
        Regex("""label = \{ Text\("([^"$]+)"\) \}""").findAll(file("app/src/main/java/com/example/ui/MyKeepApp.kt").readText()).forEach { labels += it.groupValues[1] }
        Regex("""Item\("([^"]+)"""").findAll(file("app/src/main/java/com/example/ui/components/InsightsNav.kt").readText()).forEach { labels += it.groupValues[1] }
        Regex("""Triple\("([^"]+)"""").findAll(file("app/src/main/java/com/example/ui/screens/HomeScreen.kt").readText()).forEach { labels += it.groupValues[1] }
        assertTrue(labels.size > 40)
        val missing = labels.filter { norm(it) !in names }
        assertEquals("Add these to testdata/commands.json (as a title or keyword)", emptyList<String>(), missing)
    }

    @Test
    fun `ranks the shared search examples the same as the web`() {
        val ex = json.getJSONArray("searchExamples")
        (0 until ex.length()).map { ex.getJSONObject(it) }.forEach { o ->
            val want = if (o.isNull("first")) null else o.getString("first")
            assertEquals(o.getString("query"), want, AppCommands.search(o.getString("query")).firstOrNull()?.id)
        }
        assertEquals(AppCommands.ALL.size, AppCommands.search(">", limit = 500).size)
        assertEquals("go_trash", AppCommands.search("> trash").first().id)
        assertFalse(AppCommands.search("packing list beach").any { it.group == "Ask AI" })
        assertTrue(AppCommands.search("packing list beach", ai = true).any { it.group == "Ask AI" })
        // Ctrl+K: commands above notes unless a note's title has the text and no command matches well.
        assertTrue(AppCommands.commandsFirst("imort", AppCommands.search("imort"), listOf("HP all in one info")))
        assertFalse(AppCommands.commandsFirst("imort", AppCommands.search("imort"), listOf("Imort family recipes")))
        assertTrue(AppCommands.commandsFirst("trash", AppCommands.search("trash"), listOf("Trash day")))
    }
}
