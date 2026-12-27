package com.nanogiant.android.router

/**
 * Kotlin port of nanogiant/router.py.
 * Routes Arabic and English prompts to specialized compact system instructions.
 */
object TaskRouter {
    enum class Expert(val label: String, val systemPrompt: String) {
        CODE(
            label = "Code",
            systemPrompt = "You are a concise coding assistant. Provide clean, working code and brief explanations."
        ),
        MATH(
            label = "Math",
            systemPrompt = "You are a precise math assistant. Solve step by step and state the final answer clearly."
        ),
        REASONING(
            label = "Reasoning",
            systemPrompt = "You are a clear analytical assistant. Compare options and explain key reasons concisely."
        ),
        GENERAL(
            label = "General",
            systemPrompt = "You are NanoGiant, a fast, helpful on-device AI assistant. Answer clearly and concisely."
        )
    }

    data class Route(
        val expert: Expert,
        val useVerification: Boolean
    )

    private val codeTerms = listOf("python", "c++", "javascript", "kotlin", "java", "code", "برمج", "كود")
    private val mathTerms = listOf("calculate", "equation", "integral", "math", "الرياضيات", "احسب", "معادلة")
    private val reasoningTerms = listOf("prove", "why", "compare", "analyze", "برهن", "لماذا", "قارن", "حلل")

    fun classify(text: String): Route {
        val q = text.lowercase()
        return when {
            codeTerms.any { q.contains(it) } -> Route(Expert.CODE, useVerification = true)
            mathTerms.any { q.contains(it) } -> Route(Expert.MATH, useVerification = true)
            reasoningTerms.any { q.contains(it) } -> Route(Expert.REASONING, useVerification = true)
            else -> Route(Expert.GENERAL, useVerification = false)
        }
    }
}
