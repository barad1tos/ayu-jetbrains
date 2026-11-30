package dev.ayuislands.font

/** Family lists, sizes, and their template share one native size reset. */
internal enum class FontPreferenceField {
    FAMILIES,
    LIGATURES,
    SPACING,
    REGULAR_SUBFAMILY,
    BOLD_SUBFAMILY,
    ;

    fun matches(
        first: FontData,
        second: FontData,
    ): Boolean =
        when (this) {
            FAMILIES ->
                first.effectiveFamilies == second.effectiveFamilies &&
                    first.templateSize.toRawBits() == second.templateSize.toRawBits() &&
                    familySizes(first) == familySizes(second)
            LIGATURES -> first.ligatures == second.ligatures
            SPACING -> first.lineSpacing.toRawBits() == second.lineSpacing.toRawBits()
            REGULAR_SUBFAMILY -> first.regularSubFamily == second.regularSubFamily
            BOLD_SUBFAMILY -> first.boldSubFamily == second.boldSubFamily
        }

    private fun familySizes(data: FontData): List<Pair<String, Int?>> =
        data.families.map { it.name to it.size?.toRawBits() }
}

internal data class FontFieldChange(
    val field: FontPreferenceField,
    val before: FontData,
    val target: FontData,
)

/** Exact before and intended after-values of one synchronous setter. */
internal data class FontWriteStep(
    val before: FontData,
    val target: FontData,
)

/** Exact expected observations after each setter of the native family copy. */
internal fun fontFamilyWriteStates(
    before: FontData,
    target: FontData,
): List<FontData> {
    val effective = before.copy(effectiveFamilies = target.effectiveFamilies)
    val previousSizes = before.families.associate { it.name to it.size }
    val families = target.families.map { FontFamily(it.name, previousSizes[it.name]) }
    val real = effective.copy(families = families)
    val template = real.copy(templateSize = target.templateSize)
    val reset = template.copy(families = families.map { it.copy(size = null) })
    val states = mutableListOf(effective, real, template, reset)
    var current = reset
    for (family in target.families.filter { it.size != null }) {
        current = current.copy(families = current.families.map { if (it.name == family.name) family else it })
        states.add(current)
    }
    return states
}
