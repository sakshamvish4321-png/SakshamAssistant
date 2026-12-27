package com.cailin.assistant.assistant

import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

enum class DuringCallTaskType(val label: String, val requiresApprovalByDefault: Boolean) {
    CREATE_NOTE("create note", false),
    CREATE_REMINDER("save reminder", false),
    SEARCH_CONTACTS("search contacts", false),
    CHECK_CALENDAR("check calendar", false),
    CALCULATE("calculate", false),
    OPEN_APP("open app", true),
    PREPARE_MESSAGE_DRAFT("prepare message draft", true),
    UI_AUTOMATION("ui automation", true)
}

enum class AssistantTaskStatus(val label: String) {
    QUEUED("queued"),
    AWAITING_APPROVAL("awaiting approval"),
    RUNNING("running"),
    COMPLETED("completed"),
    FAILED("failed"),
    CANCELLED("cancelled")
}

data class AssistantTaskRequest(
    val id: String = UUID.randomUUID().toString().take(8),
    val type: DuringCallTaskType,
    val title: String,
    val payload: String,
    val secondaryPayload: String = "",
    val requiresApproval: Boolean = type.requiresApprovalByDefault,
    val status: AssistantTaskStatus = if (requiresApproval) AssistantTaskStatus.AWAITING_APPROVAL else AssistantTaskStatus.QUEUED,
    val progressPct: Int = 0,
    val resultMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

data class TaskRunOutcome(
    val ok: Boolean,
    val message: String
)

/**
 * Independent During-Call AI Task Engine supporting multiple queued tasks,
 * explicit user approval gates for sensitive actions, progress updates,
 * cancellation, and retry-based error recovery.
 */
class DuringCallTaskEngine(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val executor: suspend (AssistantTaskRequest, (Int) -> Unit) -> TaskRunOutcome
) {
    private val _tasks = MutableStateFlow<List<AssistantTaskRequest>>(emptyList())
    val tasks: StateFlow<List<AssistantTaskRequest>> = _tasks.asStateFlow()

    private val queueLock = Any()
    private val activeJobs = HashMap<String, Job>()
    private var workerRunning = false

    fun enqueue(request: AssistantTaskRequest): AssistantTaskRequest {
        val normalized = if (request.requiresApproval) {
            request.copy(status = AssistantTaskStatus.AWAITING_APPROVAL, progressPct = 0)
        } else {
            request.copy(status = AssistantTaskStatus.QUEUED, progressPct = 0)
        }
        synchronized(queueLock) {
            _tasks.value = (listOf(normalized) + _tasks.value).take(MAX_HISTORY)
        }
        DiagnosticLogger.log("TaskEngine", "Queued ${normalized.type.label}: ${normalized.title}")
        if (!normalized.requiresApproval) {
            drainQueue()
        }
        return normalized
    }

    fun approveTask(taskId: String): Boolean {
        var found = false
        synchronized(queueLock) {
            _tasks.value = _tasks.value.map { task ->
                if (task.id == taskId && task.status == AssistantTaskStatus.AWAITING_APPROVAL) {
                    found = true
                    task.copy(status = AssistantTaskStatus.QUEUED, resultMessage = "Approved by user")
                } else {
                    task
                }
            }
        }
        if (found) drainQueue()
        return found
    }

    fun rejectOrCancelTask(taskId: String): Boolean {
        var updated = false
        synchronized(queueLock) {
            activeJobs.remove(taskId)?.cancel()
            _tasks.value = _tasks.value.map { task ->
                if (task.id == taskId && task.status in setOf(
                        AssistantTaskStatus.QUEUED,
                        AssistantTaskStatus.AWAITING_APPROVAL,
                        AssistantTaskStatus.RUNNING
                    )
                ) {
                    updated = true
                    task.copy(
                        status = AssistantTaskStatus.CANCELLED,
                        resultMessage = "Cancelled by user"
                    )
                } else {
                    task
                }
            }
        }
        return updated
    }

    fun retryFailedTask(taskId: String): Boolean {
        var retried = false
        synchronized(queueLock) {
            _tasks.value = _tasks.value.map { task ->
                if (task.id == taskId && task.status == AssistantTaskStatus.FAILED) {
                    retried = true
                    task.copy(
                        status = AssistantTaskStatus.QUEUED,
                        progressPct = 0,
                        resultMessage = "Retrying..."
                    )
                } else {
                    task
                }
            }
        }
        if (retried) drainQueue()
        return retried
    }

    fun cancelAllActive() {
        synchronized(queueLock) {
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            _tasks.value = _tasks.value.map { task ->
                if (task.status == AssistantTaskStatus.QUEUED ||
                    task.status == AssistantTaskStatus.AWAITING_APPROVAL ||
                    task.status == AssistantTaskStatus.RUNNING
                ) {
                    task.copy(status = AssistantTaskStatus.CANCELLED, resultMessage = "Stopped")
                } else {
                    task
                }
            }
            workerRunning = false
        }
    }

    fun clearFinished() {
        synchronized(queueLock) {
            _tasks.value = _tasks.value.filter {
                it.status == AssistantTaskStatus.QUEUED ||
                    it.status == AssistantTaskStatus.AWAITING_APPROVAL ||
                    it.status == AssistantTaskStatus.RUNNING
            }
        }
    }

    private fun drainQueue() {
        synchronized(queueLock) {
            if (workerRunning) return
            workerRunning = true
        }
        scope.launch {
            try {
                while (true) {
                    val next = synchronized(queueLock) {
                        _tasks.value.lastOrNull { it.status == AssistantTaskStatus.QUEUED }
                    } ?: break

                    updateTask(next.id) {
                        it.copy(status = AssistantTaskStatus.RUNNING, progressPct = 15)
                    }

                    val job = scope.launch {
                        val outcome = runCatching {
                            executor(next) { pct ->
                                updateTask(next.id) { cur ->
                                    if (cur.status == AssistantTaskStatus.RUNNING) {
                                        cur.copy(progressPct = pct.coerceIn(0, 99))
                                    } else {
                                        cur
                                    }
                                }
                            }
                        }.getOrElse { err ->
                            TaskRunOutcome(false, err.message ?: "Unexpected task error")
                        }

                        updateTask(next.id) { cur ->
                            if (cur.status == AssistantTaskStatus.CANCELLED) {
                                cur
                            } else {
                                cur.copy(
                                    status = if (outcome.ok) AssistantTaskStatus.COMPLETED else AssistantTaskStatus.FAILED,
                                    progressPct = if (outcome.ok) 100 else cur.progressPct,
                                    resultMessage = outcome.message
                                )
                            }
                        }
                    }
                    synchronized(queueLock) { activeJobs[next.id] = job }
                    job.join()
                    synchronized(queueLock) { activeJobs.remove(next.id) }
                }
            } finally {
                synchronized(queueLock) {
                    workerRunning = false
                }
            }
        }
    }

    private fun updateTask(id: String, transform: (AssistantTaskRequest) -> AssistantTaskRequest) {
        synchronized(queueLock) {
            _tasks.value = _tasks.value.map { if (it.id == id) transform(it) else it }
        }
    }

    private companion object {
        const val MAX_HISTORY = 40
    }
}
