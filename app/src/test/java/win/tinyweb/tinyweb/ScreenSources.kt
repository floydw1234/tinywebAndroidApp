package win.tinyweb.tinyweb

import java.io.File

/**
 * Every screen's source, joined: some tests pin what the screens say
 * by reading them, and must see all of them wherever a screen lives,
 * so that "no screen says this" means no screen.
 */
internal fun screenSources(): String {
    val dir = listOf("src/main/java/win/tinyweb/tinyweb", "app/src/main/java/win/tinyweb/tinyweb")
        .map(::File).first { it.isDirectory }
    val screens = dir.listFiles { f -> f.extension == "kt" }!!.sorted().map { it.readText() }
        .filter { it.contains("@Composable") }
    check(screens.isNotEmpty()) { "no screens found in ${dir.absolutePath}" }
    return screens.joinToString("\n")
}

/** One top-level declaration from the screens, by [name]: from its first line to the bracket that closes it. */
internal fun screenSection(name: String): String {
    val all = screenSources()
    val starts = Regex("""(?m)^(?:@Composable )?(?:(?:private|internal) )?(?:fun|val|data class) ${Regex.escape(name)}\b""").findAll(all).toList()
    check(starts.size == 1) { "$name is declared ${starts.size} times in the screens" }
    val rest = all.substring(starts.single().range.first)
    val end = checkNotNull(Regex("""\n(?:\}|\)$)""", RegexOption.MULTILINE).find(rest)) { "$name never closes" }
    return rest.substring(0, end.range.last + 1)
}

/** The family model and the controllers its features live in, joined, for the same reason as [screenSources]. */
internal fun modelSources(): String {
    val dir = listOf("src/main/java/win/tinyweb/tinyweb", "app/src/main/java/win/tinyweb/tinyweb")
        .map(::File).first { it.isDirectory }
    val controllers = dir.listFiles { f -> f.name.endsWith("Controller.kt") || f.name == "RelayServers.kt" }!!.sorted()
    check(controllers.isNotEmpty()) { "no controllers found in ${dir.absolutePath}" }
    return (listOf(File(dir, "AppViewModel.kt")) + controllers).joinToString("\n") { it.readText() }
}
