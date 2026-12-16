package win.tinyweb.tinyweb

/**
 * Wording for the family switcher (brief `BRIEF-switcher-android`): the
 * current family is always named, switching is an explicit labeled action,
 * and the switch confirmation says in plain words what changes. Pure value
 * logic: no Compose, no storage — Front Door and Utility Room share these
 * strings so they cannot drift apart. Mirrors iOS `FamilySwitcherClarity`.
 */
object FamilySwitcherClarity {

    /** Caption under the current-family banner, in both switchers. */
    const val bannerCaption = "People, Messages and Events show this family."

    /** Label on the active family's row (replaces bare "Active"). */
    const val currentFamilyLabel = "Current family"

    private fun cleaned(name: String?): String? {
        val trimmed = name?.trim() ?: return null
        return trimmed.takeIf { it.isNotEmpty() }
    }

    /** Banner naming the family on screen, e.g. "You're in The Smiths". */
    fun currentFamilyBanner(activeName: String?): String? {
        val name = cleaned(activeName) ?: return null
        return "You're in $name"
    }

    /** Explicit action on each non-active row, e.g. "Switch to The Smiths". */
    fun switchButtonTitle(targetName: String?): String {
        val name = cleaned(targetName) ?: return "Switch to this family"
        return "Switch to $name"
    }

    fun confirmationTitle(targetName: String?): String =
        "${switchButtonTitle(targetName)}?"

    fun confirmationMessage(currentName: String?, targetName: String?): String {
        val target = cleaned(targetName) ?: "this family"
        val shows = "People, Messages and Events will show $target instead."
        val safe = "Nothing is deleted — you can switch back any time."
        val current = cleaned(currentName)
        return if (current == null) {
            "$shows $safe"
        } else {
            "You'll leave $current. $shows $safe"
        }
    }

    fun isSwitchable(familyIndex: Int, activeFamilyIndex: Int): Boolean =
        familyIndex != activeFamilyIndex

    /** With fewer than two families there is nothing to switch between. */
    fun showsSwitchControls(familyCount: Int): Boolean = familyCount >= 2
}