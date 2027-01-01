package com.minibrain.app.ai

/**
 * Bounded agent loop for Mini Brain.
 *
 * The model proposes structured steps; only registered tools can execute.
 * Sensitive tools must request explicit user approval before execution.
 */
data class AgentRequest(
    val goal: String,
    val conversation: List<AgentMessage> = emptyList(),
    val memory: List<String> = emptyList()
)

data class AgentMessage(val role: String, val content: String)

data class AgentStep(
    val toolName: String,
    val input: Map<String, String>,
    val rationale: String
)

data class AgentPlan(
    val summary: String,
    val steps: List<AgentStep>,
    val finalResponse: String? = null
)

data class AgentToolResult(
    val success: Boolean,
    val output: String,
    val requiresApproval: Boolean = false
)

data class AgentRunResult(
    val success: Boolean,
    val response: String,
    val completedSteps: Int,
    val stoppedForApproval: Boolean = false
)

enum class AgentRisk { SAFE, SENSITIVE }

interface AgentTool {
    val name: String
    val description: String
    val risk: AgentRisk
    suspend fun execute(input: Map<String, String>): AgentToolResult
}

interface AgentPlanner {
    suspend fun plan(request: AgentRequest, observations: List<String>): AgentPlan
}

fun interface AgentApproval {
    suspend fun approve(step: AgentStep, tool: AgentTool): Boolean
}

fun interface AgentObserver {
    suspend fun onEvent(message: String)
}

class AgentToolRegistry(tools: List<AgentTool>) {
    private val registered = tools.associateBy { it.name }

    fun find(name: String): AgentTool? = registered[name]

    fun descriptions(): List<String> = registered.values.map {
        "${it.name}: ${it.description} (risk=${it.risk.name.lowercase()})"
    }
}

/**
 * Executes a plan in a bounded observe-plan-act loop.
 * It never executes arbitrary code or unknown tool names.
 */
class AutonomousAgent(
    private val planner: AgentPlanner,
    private val tools: AgentToolRegistry,
    private val approval: AgentApproval,
    private val observer: AgentObserver = AgentObserver { },
    private val maxSteps: Int = 5
) {
    suspend fun run(request: AgentRequest): AgentRunResult {
        require(request.goal.isNotBlank()) { "هدف خالی است." }
        val observations = mutableListOf<String>()
        var completed = 0

        repeat(maxSteps.coerceIn(1, 8)) {
            observer.onEvent("در حال برنامه‌ریزی مرحله ${completed + 1}")
            val plan = planner.plan(request, observations)
            plan.finalResponse?.takeIf { it.isNotBlank() }?.let {
                return AgentRunResult(true, it, completed)
            }

            val step = plan.steps.firstOrNull()
                ?: return AgentRunResult(
                    success = completed > 0,
                    response = plan.summary.ifBlank { "برای ادامه، اطلاعات بیشتری لازم است." },
                    completedSteps = completed
                )

            val tool = tools.find(step.toolName)
                ?: run {
                    observations += "ابزار ناشناخته رد شد: ${step.toolName}"
                    observer.onEvent("ابزار مجاز نیست: ${step.toolName}")
                    return@repeat
                }

            if (tool.risk == AgentRisk.SENSITIVE && !approval.approve(step, tool)) {
                return AgentRunResult(
                    success = false,
                    response = "برای اجرای «${tool.name}» تأیید کاربر لازم است.",
                    completedSteps = completed,
                    stoppedForApproval = true
                )
            }

            observer.onEvent("در حال اجرای ابزار: ${tool.name}")
            val result = try {
                tool.execute(step.input)
            } catch (error: Exception) {
                AgentToolResult(false, error.message ?: "خطای اجرای ابزار")
            }

            observations += "${tool.name}: ${if (result.success) "موفق" else "ناموفق"} — ${result.output}"
            if (result.requiresApproval) {
                return AgentRunResult(false, result.output, completed, stoppedForApproval = true)
            }
            completed++
        }

        return AgentRunResult(
            success = false,
            response = "به سقف امن مراحل رسیدم؛ نتیجه‌های ثبت‌شده: ${observations.takeLast(3).joinToString(" | ")}",
            completedSteps = completed
        )
    }
}
