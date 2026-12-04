package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ConditionOption

/** 照搬网页 CONDITION_FROM_AI_CANDIDATES：AI 判定 → 可能的选项 name（小写）。 */
val CONDITION_FROM_AI_CANDIDATES: Map<String, List<String>> = mapOf(
    "new" to listOf("new"),
    "good" to listOf("good"),
    "fair" to listOf("fair", "warning"),
    "damage" to listOf("damaged", "damage", "defective", "broken")
)

/** 找到对应选项才预选，不自动造新值（设计 §6.4）。 */
fun preselectCondition(aiCondition: String?, options: List<ConditionOption>): String? {
    val key = aiCondition?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val candidates = CONDITION_FROM_AI_CANDIDATES[key] ?: return null
    return options.firstOrNull { it.name.trim().lowercase() in candidates }?.name
}
