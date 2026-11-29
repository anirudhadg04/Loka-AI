package org.loka.lite.execution

import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.actions.LocalActionExecutor
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.ResponseFormatter

/** Executes built-in local integrations (notes and reminders). */
class IntegrationExecutionAdapter(
    private val localActionExecutor: LocalActionExecutor
) {
    fun execute(
        intent: LokaIntent,
        resolution: CapabilityResolution,
        responseText: String
    ): ExecutionResult? = when (intent) {
        is LokaIntent.CreateReminder -> {
            localActionExecutor.createReminder(intent.title, intent.triggerAtMillis)
            ExecutionResult(
                status = ExecutionOutcomeStatus.SUCCESS,
                message = responseText,
                methodUsed = ExecutionMethod.INTEGRATION_API,
                resolution = resolution,
                evidence = ExecutionEvidence("local_store", "Reminder '${intent.title}' persisted and scheduled.")
            )
        }
        is LokaIntent.SaveNote -> {
            localActionExecutor.saveNote(intent.content)
            ExecutionResult(
                status = ExecutionOutcomeStatus.SUCCESS,
                message = responseText,
                methodUsed = ExecutionMethod.INTEGRATION_API,
                resolution = resolution,
                evidence = ExecutionEvidence("local_store", "Note saved to SQLite.")
            )
        }
        is LokaIntent.DeleteNote -> {
            val count = localActionExecutor.deleteNotes(intent.query)
            ExecutionResult(
                status = if (count > 0) ExecutionOutcomeStatus.SUCCESS else ExecutionOutcomeStatus.PARTIAL_SUCCESS,
                message = responseText,
                methodUsed = ExecutionMethod.INTEGRATION_API,
                resolution = resolution,
                evidence = ExecutionEvidence("local_store", "Deleted $count matching note(s)."),
                affectedItemCount = count
            )
        }
        is LokaIntent.DeleteReminder -> {
            val count = localActionExecutor.deleteReminders(intent.query)
            ExecutionResult(
                status = if (count > 0) ExecutionOutcomeStatus.SUCCESS else ExecutionOutcomeStatus.PARTIAL_SUCCESS,
                message = responseText,
                methodUsed = ExecutionMethod.INTEGRATION_API,
                resolution = resolution,
                evidence = ExecutionEvidence("local_store", "Deleted $count matching reminder(s)."),
                affectedItemCount = count
            )
        }
        else -> null
    }
}
