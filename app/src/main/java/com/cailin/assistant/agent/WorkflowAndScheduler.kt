package com.cailin.assistant.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cailin.assistant.R
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.service.CailinController
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.TimeUnit

data class WorkflowStepSpec(
    val description: String,
    val toolName: String,
    val argsJson: String = "{}"
)

data class SmartWorkflow(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val trigger: String,
    val steps: List<WorkflowStepSpec>,
    val enabled: Boolean = true
)

data class ScheduledAiTask(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val prompt: String,
    val intervalMinutes: Long, // 0 = one-shot after delayMinutes
    val delayMinutes: Long = 15L,
    val enabled: Boolean = true,
    val lastRunSummary: String = ""
)

/**
 * Encrypted store + WorkManager scheduler for Smart Workflows and Scheduled AI Tasks.
 */
class WorkflowAndSchedulerStore(
    context: Context,
    private val vault: EncryptedVault
) {
    private val appContext = context.applicationContext
    private val gson = Gson()

    private val _workflows = MutableStateFlow(loadWorkflows())
    val workflows: StateFlow<List<SmartWorkflow>> = _workflows.asStateFlow()

    private val _scheduledTasks = MutableStateFlow(loadTasks())
    val scheduledTasks: StateFlow<List<ScheduledAiTask>> = _scheduledTasks.asStateFlow()

    fun addWorkflow(name: String, trigger: String, steps: List<WorkflowStepSpec>): SmartWorkflow? {
        val cleanName = name.trim().take(60)
        val cleanTrig = trigger.trim().take(60)
        if (cleanName.isEmpty() || steps.isEmpty()) return null
        val wf = SmartWorkflow(name = cleanName, trigger = cleanTrig.ifEmpty { cleanName }, steps = steps)
        val next = (listOf(wf) + _workflows.value).take(25)
        persistWorkflows(next)
        return wf
    }

    fun removeWorkflow(id: String) {
        persistWorkflows(_workflows.value.filterNot { it.id == id })
    }

    fun scheduleTask(title: String, prompt: String, intervalMinutes: Long, delayMinutes: Long): ScheduledAiTask? {
        val t = title.trim().take(60)
        val p = prompt.trim().take(300)
        if (t.isEmpty() || p.isEmpty()) return null
        val task = ScheduledAiTask(
            title = t,
            prompt = p,
            intervalMinutes = intervalMinutes.coerceAtLeast(0L),
            delayMinutes = delayMinutes.coerceAtLeast(1L),
            enabled = true
        )
        val next = (listOf(task) + _scheduledTasks.value).take(20)
        persistTasks(next)
        enqueueWork(task)
        return task
    }

    fun cancelTask(id: String) {
        runCatching {
            WorkManager.getInstance(appContext).cancelUniqueWork("cailin_task_$id")
        }
        persistTasks(_scheduledTasks.value.filterNot { it.id == id })
    }

    fun updateTaskResult(id: String, summary: String) {
        val next = _scheduledTasks.value.map {
            if (it.id == id) it.copy(lastRunSummary = summary.take(240)) else it
        }
        persistTasks(next)
    }

    private fun enqueueWork(task: ScheduledAiTask) {
        val input = Data.Builder()
            .putString(ScheduledTaskWorker.KEY_TASK_ID, task.id)
            .putString(ScheduledTaskWorker.KEY_TITLE, task.title)
            .putString(ScheduledTaskWorker.KEY_PROMPT, task.prompt)
            .build()

        val wm = WorkManager.getInstance(appContext)
        if (task.intervalMinutes >= 15L) {
            val req = PeriodicWorkRequestBuilder<ScheduledTaskWorker>(
                task.intervalMinutes, TimeUnit.MINUTES
            ).setInputData(input).build()
            wm.enqueueUniquePeriodicWork(
                "cailin_task_${task.id}",
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        } else {
            val req = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
                .setInitialDelay(task.delayMinutes.coerceAtLeast(1L), TimeUnit.MINUTES)
                .setInputData(input)
                .build()
            wm.enqueueUniqueWork(
                "cailin_task_${task.id}",
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }

    private fun loadWorkflows(): List<SmartWorkflow> {
        val raw = vault.getString(KEY_WORKFLOWS, "")
        if (raw.isBlank()) {
            return listOf(
                SmartWorkflow(
                    id = "wf_focus",
                    name = "Focus Mode",
                    trigger = "start focus workflow",
                    steps = listOf(
                        WorkflowStepSpec("Set ringer to vibrate", "set_ringer_mode", """{"mode":"vibrate"}"""),
                        WorkflowStepSpec("Dim screen brightness to 40%", "set_brightness", """{"percent":40}""")
                    )
                ),
                SmartWorkflow(
                    id = "wf_status",
                    name = "Morning Status",
                    trigger = "morning status workflow",
                    steps = listOf(
                        WorkflowStepSpec("Read device status", "get_device_status", "{}"),
                        WorkflowStepSpec("Fetch daily news", "get_news", """{"topic":"technology"}""")
                    )
                )
            )
        }
        return runCatching {
            gson.fromJson<List<SmartWorkflow>>(raw, object : TypeToken<List<SmartWorkflow>>() {}.type).orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun loadTasks(): List<ScheduledAiTask> = runCatching {
        val raw = vault.getString(KEY_TASKS, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<ScheduledAiTask>>(raw, object : TypeToken<List<ScheduledAiTask>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private fun persistWorkflows(list: List<SmartWorkflow>) {
        vault.putString(KEY_WORKFLOWS, gson.toJson(list))
        _workflows.value = list
    }

    private fun persistTasks(list: List<ScheduledAiTask>) {
        vault.putString(KEY_TASKS, gson.toJson(list))
        _scheduledTasks.value = list
    }

    private companion object {
        const val KEY_WORKFLOWS = "agent_workflows_json"
        const val KEY_TASKS = "agent_scheduled_tasks_json"
    }
}

class ScheduledTaskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID).orEmpty()
        val title = inputData.getString(KEY_TITLE) ?: "Cailin Task"
        val prompt = inputData.getString(KEY_PROMPT).orEmpty()
        if (prompt.isBlank()) return Result.success()

        val controller = CailinController.get(applicationContext)
        val reply = controller.multiLlmRouter.generate(
            prompt = prompt,
            systemPrompt = "You are Cailin running a scheduled background task. Give a concise 2-3 sentence result."
        )
        val summary = if (reply.ok) reply.text else reply.error
        if (taskId.isNotEmpty()) {
            controller.workflowStore.updateTaskResult(taskId, summary)
        }
        postNotification(title, summary)
        return Result.success()
    }

    private fun postNotification(title: String, body: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Cailin Tasks", NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body.take(160))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() and 0xFFFFFF).toInt(), notif)
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_TITLE = "title"
        const val KEY_PROMPT = "prompt"
        private const val CHANNEL_ID = "cailin_tasks_channel"
    }
}
