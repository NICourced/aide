package dev.aide.client.ui.strings

import androidx.compose.runtime.Composable
import dev.aide.client.ui.resources.Res
import dev.aide.client.ui.resources.action_back
import dev.aide.client.ui.resources.action_settings
import dev.aide.client.ui.resources.inbox_empty
import dev.aide.client.ui.resources.inbox_title
import dev.aide.client.ui.resources.packet_status_accepted
import dev.aide.client.ui.resources.packet_status_awaiting_review
import dev.aide.client.ui.resources.packet_status_in_progress
import dev.aide.client.ui.resources.packet_status_rejected
import dev.aide.client.ui.resources.agent_open_log
import dev.aide.client.ui.resources.agent_open_snapshots
import dev.aide.client.ui.resources.agent_pause_run
import dev.aide.client.ui.resources.agent_post_task
import dev.aide.client.ui.resources.agent_resume_run
import dev.aide.client.ui.resources.agent_stop_run
import dev.aide.client.ui.resources.tool_approval_allow_once
import dev.aide.client.ui.resources.tool_approval_allow_session
import dev.aide.client.ui.resources.tool_approval_arguments
import dev.aide.client.ui.resources.tool_approval_deny
import dev.aide.client.ui.resources.tool_approval_rollback
import dev.aide.client.ui.resources.tool_approval_title
import dev.aide.client.ui.resources.tool_approval_tool
import dev.aide.client.ui.resources.tool_approval_what_execute
import dev.aide.client.ui.resources.tool_approval_what_read
import dev.aide.client.ui.resources.tool_approval_what_write
import dev.aide.client.ui.resources.agent_plan_approve
import dev.aide.client.ui.resources.agent_plan_comment_hint
import dev.aide.client.ui.resources.agent_plan_replan
import dev.aide.client.ui.resources.agent_plan_title
import dev.aide.client.ui.resources.agent_request_failed
import dev.aide.client.ui.resources.agent_task_hint
import dev.aide.client.ui.resources.agent_title
import dev.aide.client.ui.resources.app_name
import dev.aide.client.ui.resources.call_log_arguments
import dev.aide.client.ui.resources.call_log_approval
import dev.aide.client.ui.resources.call_log_approval_allowed_always
import dev.aide.client.ui.resources.call_log_approval_allowed_once
import dev.aide.client.ui.resources.call_log_approval_allowed_session
import dev.aide.client.ui.resources.call_log_approval_denied
import dev.aide.client.ui.resources.call_log_cost
import dev.aide.client.ui.resources.call_log_cost_unknown
import dev.aide.client.ui.resources.call_log_detail_error
import dev.aide.client.ui.resources.call_log_duration
import dev.aide.client.ui.resources.call_log_empty
import dev.aide.client.ui.resources.call_log_error
import dev.aide.client.ui.resources.call_log_load_older
import dev.aide.client.ui.resources.call_log_no_result
import dev.aide.client.ui.resources.call_log_no_run
import dev.aide.client.ui.resources.call_log_outcome_denied
import dev.aide.client.ui.resources.call_log_outcome_failure
import dev.aide.client.ui.resources.call_log_outcome_success
import dev.aide.client.ui.resources.call_log_outcome_timeout
import dev.aide.client.ui.resources.call_log_result
import dev.aide.client.ui.resources.call_log_summary
import dev.aide.client.ui.resources.call_log_task_label
import dev.aide.client.ui.resources.call_log_title
import dev.aide.client.ui.resources.call_log_tool_all
import dev.aide.client.ui.resources.call_log_tool_label
import dev.aide.client.ui.resources.call_log_truncated
import dev.aide.client.ui.resources.connection_closed
import dev.aide.client.ui.resources.connection_connecting
import dev.aide.client.ui.resources.connection_incompatible_client_outdated
import dev.aide.client.ui.resources.connection_incompatible_host_outdated
import dev.aide.client.ui.resources.connection_incompatible_malformed
import dev.aide.client.ui.resources.connection_reconnecting
import dev.aide.client.ui.resources.plan_step_done
import dev.aide.client.ui.resources.plan_step_failed
import dev.aide.client.ui.resources.plan_step_line
import dev.aide.client.ui.resources.plan_step_pending
import dev.aide.client.ui.resources.plan_step_skipped
import dev.aide.client.ui.resources.repo_file_title
import dev.aide.client.ui.resources.repo_file_truncated
import dev.aide.client.ui.resources.repo_header_branch
import dev.aide.client.ui.resources.repo_header_root
import dev.aide.client.ui.resources.repo_tree_title
import dev.aide.client.ui.resources.repo_tree_truncated
import dev.aide.client.ui.resources.run_metrics_cost
import dev.aide.client.ui.resources.run_metrics_cost_unknown
import dev.aide.client.ui.resources.run_metrics_duration
import dev.aide.client.ui.resources.run_metrics_line
import dev.aide.client.ui.resources.run_metrics_task
import dev.aide.client.ui.resources.run_metrics_task_unknown
import dev.aide.client.ui.resources.run_state_failed
import dev.aide.client.ui.resources.run_state_finished
import dev.aide.client.ui.resources.run_state_interrupted
import dev.aide.client.ui.resources.run_state_none
import dev.aide.client.ui.resources.run_state_paused
import dev.aide.client.ui.resources.run_state_planned
import dev.aide.client.ui.resources.run_state_running
import dev.aide.client.ui.resources.run_state_stopped
import dev.aide.client.ui.resources.task_failure_generic
import dev.aide.client.ui.resources.task_failure_host_restart
import dev.aide.client.ui.resources.task_failure_not_configured
import dev.aide.client.ui.resources.task_failure_plan_awaiting_confirmation
import dev.aide.client.ui.resources.task_failure_plan_unreadable
import dev.aide.client.ui.resources.task_failure_user_stop
import dev.aide.client.ui.resources.task_status_accepted
import dev.aide.client.ui.resources.task_status_failed
import dev.aide.client.ui.resources.task_status_none
import dev.aide.client.ui.resources.task_status_queued
import dev.aide.client.ui.resources.task_status_rejected
import dev.aide.client.ui.resources.task_status_review
import dev.aide.client.ui.resources.task_status_running
import dev.aide.client.ui.resources.settings_control_mode
import dev.aide.client.ui.resources.settings_control_mode_buttons
import dev.aide.client.ui.resources.settings_control_mode_gestures
import dev.aide.client.ui.resources.settings_control_mode_hybrid
import dev.aide.client.ui.resources.settings_host_endpoint
import dev.aide.client.ui.resources.settings_host_endpoint_apply
import dev.aide.client.ui.resources.settings_host_endpoint_hint
import dev.aide.client.ui.resources.settings_host_endpoint_restart
import dev.aide.client.ui.resources.settings_model_add
import dev.aide.client.ui.resources.settings_model_catalog
import dev.aide.client.ui.resources.settings_model_check
import dev.aide.client.ui.resources.provider_type_anthropic
import dev.aide.client.ui.resources.provider_type_openai_compatible
import dev.aide.client.ui.resources.settings_model_check_failed
import dev.aide.client.ui.resources.settings_model_check_not_configured
import dev.aide.client.ui.resources.settings_model_check_unreadable
import dev.aide.client.ui.resources.settings_model_error_unreachable
import dev.aide.client.ui.resources.settings_model_rejection_base_url
import dev.aide.client.ui.resources.settings_model_rejection_context
import dev.aide.client.ui.resources.settings_model_rejection_duplicate_alias
import dev.aide.client.ui.resources.settings_model_rejection_max_output
import dev.aide.client.ui.resources.settings_model_rejection_unknown_provider
import dev.aide.client.ui.resources.settings_model_check_missing_key
import dev.aide.client.ui.resources.settings_model_check_missing_key_or_store
import dev.aide.client.ui.resources.settings_model_check_ok
import dev.aide.client.ui.resources.settings_model_check_rate_limited
import dev.aide.client.ui.resources.settings_model_check_unauthorized
import dev.aide.client.ui.resources.settings_model_check_unknown_model
import dev.aide.client.ui.resources.settings_model_check_unsupported
import dev.aide.client.ui.resources.settings_model_custom
import dev.aide.client.ui.resources.settings_model_default
import dev.aide.client.ui.resources.settings_model_default_none
import dev.aide.client.ui.resources.settings_model_field_alias
import dev.aide.client.ui.resources.settings_model_field_base_url
import dev.aide.client.ui.resources.settings_model_field_context
import dev.aide.client.ui.resources.settings_model_field_display_name
import dev.aide.client.ui.resources.settings_model_field_id
import dev.aide.client.ui.resources.settings_model_field_key_env
import dev.aide.client.ui.resources.settings_model_field_key_env_hint
import dev.aide.client.ui.resources.settings_model_field_max_output
import dev.aide.client.ui.resources.settings_model_field_model
import dev.aide.client.ui.resources.settings_model_field_price_in
import dev.aide.client.ui.resources.settings_model_field_price_out
import dev.aide.client.ui.resources.settings_model_field_tool_use
import dev.aide.client.ui.resources.settings_model_field_type
import dev.aide.client.ui.resources.settings_model_key_note
import dev.aide.client.ui.resources.settings_model_loading
import dev.aide.client.ui.resources.settings_model_secret_absent
import dev.aide.client.ui.resources.settings_model_secret_delete
import dev.aide.client.ui.resources.settings_model_secret_from_env
import dev.aide.client.ui.resources.settings_model_secret_in_store
import dev.aide.client.ui.resources.settings_model_secret_label
import dev.aide.client.ui.resources.settings_model_secret_reason_keyring
import dev.aide.client.ui.resources.settings_model_secret_reason_not_supported
import dev.aide.client.ui.resources.settings_model_secret_reason_tool_missing
import dev.aide.client.ui.resources.settings_model_secret_rejection_empty
import dev.aide.client.ui.resources.settings_model_secret_rejection_unknown_provider
import dev.aide.client.ui.resources.settings_model_secret_save
import dev.aide.client.ui.resources.settings_model_secret_unavailable
import dev.aide.client.ui.resources.settings_model_make_default
import dev.aide.client.ui.resources.settings_model_models
import dev.aide.client.ui.resources.settings_model_models_empty
import dev.aide.client.ui.resources.settings_model_providers
import dev.aide.client.ui.resources.settings_model_providers_empty
import dev.aide.client.ui.resources.settings_model_save
import dev.aide.client.ui.resources.settings_model_title
import dev.aide.client.ui.resources.settings_model_yes
import dev.aide.client.ui.resources.settings_model_no
import dev.aide.client.ui.resources.settings_repository_apply
import dev.aide.client.ui.resources.settings_repository_path
import dev.aide.client.ui.resources.settings_repository_path_hint
import dev.aide.client.ui.resources.settings_theme
import dev.aide.client.ui.resources.settings_theme_dark
import dev.aide.client.ui.resources.settings_theme_light
import dev.aide.client.ui.resources.settings_theme_system
import dev.aide.client.ui.resources.settings_title
import dev.aide.client.ui.resources.state_empty_repo
import dev.aide.client.ui.resources.state_empty_title
import dev.aide.client.ui.resources.state_empty_tree
import dev.aide.client.ui.resources.state_error_not_a_repo
import dev.aide.client.ui.resources.state_error_path_missing
import dev.aide.client.ui.resources.state_error_retry
import dev.aide.client.ui.resources.state_error_title
import dev.aide.client.ui.resources.state_error_config_rejected
import dev.aide.client.ui.resources.state_error_rollback_rejected
import dev.aide.client.ui.resources.state_error_workspace_closed
import dev.aide.client.ui.resources.state_loading_skeleton
import dev.aide.client.ui.resources.state_loading_title
import dev.aide.client.ui.resources.state_no_permission_body
import dev.aide.client.ui.resources.state_no_permission_title
import dev.aide.client.ui.resources.state_no_repository
import dev.aide.client.ui.resources.state_offline_body
import dev.aide.client.ui.resources.state_offline_title
import dev.aide.client.ui.resources.task_failure_missing_key
import dev.aide.client.ui.resources.task_failure_no_workspace
import dev.aide.client.ui.resources.task_failure_rate_limited
import dev.aide.client.ui.resources.task_failure_request_failed
import dev.aide.client.ui.resources.task_failure_response_truncated
import dev.aide.client.ui.resources.task_failure_response_unreadable
import dev.aide.client.ui.resources.task_failure_restore_failed
import dev.aide.client.ui.resources.task_failure_stash_conflict
import dev.aide.client.ui.resources.task_failure_stash_failed
import dev.aide.client.ui.resources.task_failure_stash_return_failed
import dev.aide.client.ui.resources.task_failure_unauthorized
import dev.aide.client.ui.resources.task_failure_unsupported
import dev.aide.client.ui.resources.task_stash_pending
import dev.aide.client.ui.resources.test_status_green
import dev.aide.client.ui.resources.test_status_infra_error
import dev.aide.client.ui.resources.test_status_none
import dev.aide.client.ui.resources.test_status_red
import dev.aide.client.ui.resources.test_status_red_truncated
import dev.aide.client.ui.resources.test_status_skipped
import dev.aide.client.ui.resources.test_status_timeout
import dev.aide.client.ui.resources.call_log_outcome_proposed
import dev.aide.client.ui.resources.run_mode_ask_before_changes
import dev.aide.client.ui.resources.run_mode_auto_apply_safe
import dev.aide.client.ui.resources.run_mode_full_auto
import dev.aide.client.ui.resources.run_mode_label
import dev.aide.client.ui.resources.run_mode_suggest_only
import dev.aide.client.ui.resources.settings_autonomy_mode
import dev.aide.client.ui.resources.settings_autonomy_mode_ask_before_changes
import dev.aide.client.ui.resources.settings_autonomy_mode_auto_apply_safe
import dev.aide.client.ui.resources.settings_autonomy_mode_full_auto
import dev.aide.client.ui.resources.settings_autonomy_mode_suggest_only
import dev.aide.client.ui.resources.settings_safe_volume_threshold_apply
import dev.aide.client.ui.resources.settings_safe_volume_threshold_current
import dev.aide.client.ui.resources.settings_safe_volume_threshold_hint
import dev.aide.client.ui.resources.settings_safe_volume_threshold_invalid
import dev.aide.client.ui.resources.settings_safe_volume_threshold_rules
import dev.aide.client.ui.resources.settings_safe_volume_threshold_title
import dev.aide.client.ui.resources.snapshot_change_added
import dev.aide.client.ui.resources.snapshot_change_deleted
import dev.aide.client.ui.resources.snapshot_change_modified
import dev.aide.client.ui.resources.snapshot_change_renamed
import dev.aide.client.ui.resources.snapshot_change_renamed_from
import dev.aide.client.ui.resources.snapshot_empty
import dev.aide.client.ui.resources.snapshot_error
import dev.aide.client.ui.resources.snapshot_preview_added
import dev.aide.client.ui.resources.snapshot_preview_files
import dev.aide.client.ui.resources.snapshot_preview_removed
import dev.aide.client.ui.resources.snapshot_close
import dev.aide.client.ui.resources.snapshot_revert
import dev.aide.client.ui.resources.snapshot_revert_confirm
import dev.aide.client.ui.resources.snapshot_revert_done
import dev.aide.client.ui.resources.snapshot_reverting
import dev.aide.client.ui.resources.snapshot_revert_error
import dev.aide.client.ui.resources.snapshot_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Единая точка доступа к строкам интерфейса (NFR-13).
 *
 * Экраны не держат литералов: тест [dev.aide.client.ui.NoLiteralUiStringsTest]
 * падает, если в общих экранах появится строковый литерал внутри composable.
 */
object Strings {

    val appName: StringResource = Res.string.app_name
    val repoHeaderBranch: StringResource = Res.string.repo_header_branch
    val repoHeaderRoot: StringResource = Res.string.repo_header_root
    val repoTreeTitle: StringResource = Res.string.repo_tree_title
    val repoFileTitle: StringResource = Res.string.repo_file_title
    val repoFileTruncated: StringResource = Res.string.repo_file_truncated
    val repoTreeTruncated: StringResource = Res.string.repo_tree_truncated

    val actionBack: StringResource = Res.string.action_back
    val actionSettings: StringResource = Res.string.action_settings

    val inboxTitle: StringResource = Res.string.inbox_title
    val inboxEmpty: StringResource = Res.string.inbox_empty
    val packetStatusAwaitingReview: StringResource = Res.string.packet_status_awaiting_review
    val packetStatusInProgress: StringResource = Res.string.packet_status_in_progress
    val packetStatusAccepted: StringResource = Res.string.packet_status_accepted
    val packetStatusRejected: StringResource = Res.string.packet_status_rejected

    val agentTitle: StringResource = Res.string.agent_title
    val agentTaskHint: StringResource = Res.string.agent_task_hint
    val agentPostTask: StringResource = Res.string.agent_post_task
    val agentOpenLog: StringResource = Res.string.agent_open_log
    val agentOpenSnapshots: StringResource = Res.string.agent_open_snapshots
    val agentPauseRun: StringResource = Res.string.agent_pause_run
    val agentResumeRun: StringResource = Res.string.agent_resume_run
    val agentStopRun: StringResource = Res.string.agent_stop_run

    val snapshotTitle: StringResource = Res.string.snapshot_title
    val snapshotEmpty: StringResource = Res.string.snapshot_empty
    val snapshotError: StringResource = Res.string.snapshot_error
    val snapshotPreviewFiles: StringResource = Res.string.snapshot_preview_files
    val snapshotPreviewAdded: StringResource = Res.string.snapshot_preview_added
    val snapshotPreviewRemoved: StringResource = Res.string.snapshot_preview_removed
    val snapshotChangeAdded: StringResource = Res.string.snapshot_change_added
    val snapshotChangeDeleted: StringResource = Res.string.snapshot_change_deleted
    val snapshotChangeModified: StringResource = Res.string.snapshot_change_modified
    val snapshotChangeRenamed: StringResource = Res.string.snapshot_change_renamed
    val snapshotChangeRenamedFrom: StringResource = Res.string.snapshot_change_renamed_from
    val snapshotRevert: StringResource = Res.string.snapshot_revert
    val snapshotReverting: StringResource = Res.string.snapshot_reverting
    val snapshotRevertError: StringResource = Res.string.snapshot_revert_error
    val snapshotRevertConfirm: StringResource = Res.string.snapshot_revert_confirm
    val snapshotRevertDone: StringResource = Res.string.snapshot_revert_done
    val snapshotClose: StringResource = Res.string.snapshot_close

    val toolApprovalTitle: StringResource = Res.string.tool_approval_title
    val toolApprovalTool: StringResource = Res.string.tool_approval_tool
    val toolApprovalArguments: StringResource = Res.string.tool_approval_arguments
    val toolApprovalWhatRead: StringResource = Res.string.tool_approval_what_read
    val toolApprovalWhatWrite: StringResource = Res.string.tool_approval_what_write
    val toolApprovalWhatExecute: StringResource = Res.string.tool_approval_what_execute
    val toolApprovalRollback: StringResource = Res.string.tool_approval_rollback
    val toolApprovalAllowOnce: StringResource = Res.string.tool_approval_allow_once
    val toolApprovalAllowSession: StringResource = Res.string.tool_approval_allow_session
    val toolApprovalDeny: StringResource = Res.string.tool_approval_deny

    val agentPlanTitle: StringResource = Res.string.agent_plan_title
    val agentPlanApprove: StringResource = Res.string.agent_plan_approve
    val agentPlanCommentHint: StringResource = Res.string.agent_plan_comment_hint
    val agentPlanReplan: StringResource = Res.string.agent_plan_replan
    val planStepLine: StringResource = Res.string.plan_step_line
    val planStepPending: StringResource = Res.string.plan_step_pending
    val planStepDone: StringResource = Res.string.plan_step_done
    val planStepFailed: StringResource = Res.string.plan_step_failed
    val planStepSkipped: StringResource = Res.string.plan_step_skipped
    val runStateNone: StringResource = Res.string.run_state_none
    val runStatePlanned: StringResource = Res.string.run_state_planned
    val runStateRunning: StringResource = Res.string.run_state_running
    val runStatePaused: StringResource = Res.string.run_state_paused
    val runStateFinished: StringResource = Res.string.run_state_finished
    val runStateFailed: StringResource = Res.string.run_state_failed
    val runStateStopped: StringResource = Res.string.run_state_stopped
    val runStateInterrupted: StringResource = Res.string.run_state_interrupted
    val runModeLabel: StringResource = Res.string.run_mode_label
    val runModeSuggestOnly: StringResource = Res.string.run_mode_suggest_only
    val runModeAskBeforeChanges: StringResource = Res.string.run_mode_ask_before_changes
    val runModeAutoApplySafe: StringResource = Res.string.run_mode_auto_apply_safe
    val runModeFullAuto: StringResource = Res.string.run_mode_full_auto
    val runMetricsDuration: StringResource = Res.string.run_metrics_duration
    val runMetricsLine: StringResource = Res.string.run_metrics_line
    val runMetricsCost: StringResource = Res.string.run_metrics_cost
    val runMetricsCostUnknown: StringResource = Res.string.run_metrics_cost_unknown
    val runMetricsTask: StringResource = Res.string.run_metrics_task
    val runMetricsTaskUnknown: StringResource = Res.string.run_metrics_task_unknown

    val taskStatusNone: StringResource = Res.string.task_status_none
    val taskStatusQueued: StringResource = Res.string.task_status_queued
    val taskStatusRunning: StringResource = Res.string.task_status_running
    val taskStatusReview: StringResource = Res.string.task_status_review
    val taskStatusAccepted: StringResource = Res.string.task_status_accepted
    val taskStatusRejected: StringResource = Res.string.task_status_rejected
    val taskStatusFailed: StringResource = Res.string.task_status_failed
    val taskFailureNotConfigured: StringResource = Res.string.task_failure_not_configured
    val taskFailurePlanUnreadable: StringResource = Res.string.task_failure_plan_unreadable
    val taskFailurePlanAwaitingConfirmation: StringResource = Res.string.task_failure_plan_awaiting_confirmation
    val taskFailureUserStop: StringResource = Res.string.task_failure_user_stop
    val taskFailureHostRestart: StringResource = Res.string.task_failure_host_restart
    val taskFailureGeneric: StringResource = Res.string.task_failure_generic
    val agentRequestFailed: StringResource = Res.string.agent_request_failed

    val callLogTitle: StringResource = Res.string.call_log_title
    val callLogEmpty: StringResource = Res.string.call_log_empty
    val callLogNoRun: StringResource = Res.string.call_log_no_run
    val callLogError: StringResource = Res.string.call_log_error
    val callLogLoadOlder: StringResource = Res.string.call_log_load_older
    val callLogArguments: StringResource = Res.string.call_log_arguments
    val callLogResult: StringResource = Res.string.call_log_result
    val callLogNoResult: StringResource = Res.string.call_log_no_result
    val callLogTruncated: StringResource = Res.string.call_log_truncated
    val callLogApproval: StringResource = Res.string.call_log_approval
    val callLogApprovalAllowedOnce: StringResource = Res.string.call_log_approval_allowed_once
    val callLogApprovalAllowedSession: StringResource = Res.string.call_log_approval_allowed_session
    val callLogApprovalAllowedAlways: StringResource = Res.string.call_log_approval_allowed_always
    val callLogApprovalDenied: StringResource = Res.string.call_log_approval_denied
    val callLogSummary: StringResource = Res.string.call_log_summary
    val callLogDetailError: StringResource = Res.string.call_log_detail_error
    val callLogDuration: StringResource = Res.string.call_log_duration
    val callLogCost: StringResource = Res.string.call_log_cost
    val callLogCostUnknown: StringResource = Res.string.call_log_cost_unknown
    val callLogOutcomeSuccess: StringResource = Res.string.call_log_outcome_success
    val callLogOutcomeFailure: StringResource = Res.string.call_log_outcome_failure
    val callLogOutcomeDenied: StringResource = Res.string.call_log_outcome_denied
    val callLogOutcomeTimeout: StringResource = Res.string.call_log_outcome_timeout
    val callLogOutcomeProposed: StringResource = Res.string.call_log_outcome_proposed
    val callLogTaskLabel: StringResource = Res.string.call_log_task_label
    val callLogToolLabel: StringResource = Res.string.call_log_tool_label
    val callLogToolAll: StringResource = Res.string.call_log_tool_all

    val stateLoadingTitle: StringResource = Res.string.state_loading_title
    val stateLoadingSkeleton: StringResource = Res.string.state_loading_skeleton
    val stateEmptyTitle: StringResource = Res.string.state_empty_title
    val stateEmptyRepo: StringResource = Res.string.state_empty_repo
    val stateEmptyTree: StringResource = Res.string.state_empty_tree
    val stateNoRepository: StringResource = Res.string.state_no_repository
    val stateErrorTitle: StringResource = Res.string.state_error_title
    val stateErrorRetry: StringResource = Res.string.state_error_retry
    val stateErrorPathMissing: StringResource = Res.string.state_error_path_missing
    val stateErrorNotARepo: StringResource = Res.string.state_error_not_a_repo
    val stateErrorWorkspaceClosed: StringResource = Res.string.state_error_workspace_closed
    val stateErrorConfigRejected: StringResource = Res.string.state_error_config_rejected
    val stateErrorRollbackRejected: StringResource = Res.string.state_error_rollback_rejected
    val stateOfflineTitle: StringResource = Res.string.state_offline_title
    val stateOfflineBody: StringResource = Res.string.state_offline_body
    val stateNoPermissionTitle: StringResource = Res.string.state_no_permission_title
    val stateNoPermissionBody: StringResource = Res.string.state_no_permission_body

    val settingsTitle: StringResource = Res.string.settings_title
    val settingsRepositoryPath: StringResource = Res.string.settings_repository_path
    val settingsRepositoryPathHint: StringResource = Res.string.settings_repository_path_hint
    val settingsRepositoryApply: StringResource = Res.string.settings_repository_apply
    val settingsHostEndpoint: StringResource = Res.string.settings_host_endpoint
    val settingsHostEndpointHint: StringResource = Res.string.settings_host_endpoint_hint
    val settingsHostEndpointApply: StringResource = Res.string.settings_host_endpoint_apply
    val settingsHostEndpointRestart: StringResource = Res.string.settings_host_endpoint_restart
    val settingsTheme: StringResource = Res.string.settings_theme
    val settingsThemeSystem: StringResource = Res.string.settings_theme_system
    val settingsThemeLight: StringResource = Res.string.settings_theme_light
    val settingsThemeDark: StringResource = Res.string.settings_theme_dark
    val settingsControlMode: StringResource = Res.string.settings_control_mode
    val settingsControlModeGestures: StringResource = Res.string.settings_control_mode_gestures
    val settingsControlModeButtons: StringResource = Res.string.settings_control_mode_buttons
    val settingsControlModeHybrid: StringResource = Res.string.settings_control_mode_hybrid

    val settingsAutonomyMode: StringResource = Res.string.settings_autonomy_mode
    val settingsAutonomyModeSuggestOnly: StringResource = Res.string.settings_autonomy_mode_suggest_only
    val settingsAutonomyModeAskBeforeChanges: StringResource = Res.string.settings_autonomy_mode_ask_before_changes
    val settingsAutonomyModeAutoApplySafe: StringResource = Res.string.settings_autonomy_mode_auto_apply_safe
    val settingsAutonomyModeFullAuto: StringResource = Res.string.settings_autonomy_mode_full_auto

    val settingsSafeVolumeThresholdTitle: StringResource = Res.string.settings_safe_volume_threshold_title
    val settingsSafeVolumeThresholdHint: StringResource = Res.string.settings_safe_volume_threshold_hint
    val settingsSafeVolumeThresholdApply: StringResource = Res.string.settings_safe_volume_threshold_apply
    val settingsSafeVolumeThresholdInvalid: StringResource = Res.string.settings_safe_volume_threshold_invalid
    val settingsSafeVolumeThresholdCurrent: StringResource = Res.string.settings_safe_volume_threshold_current
    val settingsSafeVolumeThresholdRules: StringResource = Res.string.settings_safe_volume_threshold_rules

    val settingsModelTitle: StringResource = Res.string.settings_model_title
    val settingsModelLoading: StringResource = Res.string.settings_model_loading
    val settingsModelKeyNote: StringResource = Res.string.settings_model_key_note
    val settingsModelDefault: StringResource = Res.string.settings_model_default
    val settingsModelDefaultNone: StringResource = Res.string.settings_model_default_none
    val settingsModelProviders: StringResource = Res.string.settings_model_providers
    val settingsModelProvidersEmpty: StringResource = Res.string.settings_model_providers_empty
    val settingsModelModels: StringResource = Res.string.settings_model_models
    val settingsModelModelsEmpty: StringResource = Res.string.settings_model_models_empty
    val settingsModelCatalog: StringResource = Res.string.settings_model_catalog
    val settingsModelAdd: StringResource = Res.string.settings_model_add
    val settingsModelYes: StringResource = Res.string.settings_model_yes
    val settingsModelNo: StringResource = Res.string.settings_model_no
    val settingsModelMakeDefault: StringResource = Res.string.settings_model_make_default
    val settingsModelCheck: StringResource = Res.string.settings_model_check
    val settingsModelSave: StringResource = Res.string.settings_model_save
    val settingsModelCustom: StringResource = Res.string.settings_model_custom
    val settingsModelFieldId: StringResource = Res.string.settings_model_field_id
    val settingsModelFieldBaseUrl: StringResource = Res.string.settings_model_field_base_url
    val settingsModelFieldKeyEnv: StringResource = Res.string.settings_model_field_key_env
    val settingsModelFieldKeyEnvHint: StringResource = Res.string.settings_model_field_key_env_hint
    val settingsModelFieldType: StringResource = Res.string.settings_model_field_type
    val settingsModelFieldAlias: StringResource = Res.string.settings_model_field_alias
    val settingsModelFieldModel: StringResource = Res.string.settings_model_field_model
    val settingsModelFieldDisplayName: StringResource = Res.string.settings_model_field_display_name
    val settingsModelFieldContext: StringResource = Res.string.settings_model_field_context
    val settingsModelFieldMaxOutput: StringResource = Res.string.settings_model_field_max_output
    val settingsModelFieldToolUse: StringResource = Res.string.settings_model_field_tool_use
    val settingsModelFieldPriceIn: StringResource = Res.string.settings_model_field_price_in
    val settingsModelFieldPriceOut: StringResource = Res.string.settings_model_field_price_out
    val settingsModelCheckOk: StringResource = Res.string.settings_model_check_ok
    val settingsModelCheckMissingKey: StringResource = Res.string.settings_model_check_missing_key
    val settingsModelCheckUnauthorized: StringResource = Res.string.settings_model_check_unauthorized
    val settingsModelCheckRateLimited: StringResource = Res.string.settings_model_check_rate_limited
    val settingsModelCheckUnsupported: StringResource = Res.string.settings_model_check_unsupported
    val settingsModelCheckUnknownModel: StringResource = Res.string.settings_model_check_unknown_model
    val settingsModelCheckNotConfigured: StringResource = Res.string.settings_model_check_not_configured
    val settingsModelCheckUnreadable: StringResource = Res.string.settings_model_check_unreadable
    val settingsModelCheckFailed: StringResource = Res.string.settings_model_check_failed
    val settingsModelCheckMissingKeyOrStore: StringResource = Res.string.settings_model_check_missing_key_or_store
    val settingsModelSecretInStore: StringResource = Res.string.settings_model_secret_in_store
    val settingsModelSecretFromEnv: StringResource = Res.string.settings_model_secret_from_env
    val settingsModelSecretAbsent: StringResource = Res.string.settings_model_secret_absent
    val settingsModelSecretUnavailable: StringResource = Res.string.settings_model_secret_unavailable
    val settingsModelSecretReasonNotSupported: StringResource = Res.string.settings_model_secret_reason_not_supported
    val settingsModelSecretReasonKeyring: StringResource = Res.string.settings_model_secret_reason_keyring
    val settingsModelSecretReasonToolMissing: StringResource = Res.string.settings_model_secret_reason_tool_missing
    val settingsModelSecretLabel: StringResource = Res.string.settings_model_secret_label
    val settingsModelSecretSave: StringResource = Res.string.settings_model_secret_save
    val settingsModelSecretDelete: StringResource = Res.string.settings_model_secret_delete
    val settingsModelSecretRejectionEmpty: StringResource = Res.string.settings_model_secret_rejection_empty
    val settingsModelSecretRejectionUnknownProvider: StringResource =
        Res.string.settings_model_secret_rejection_unknown_provider
    val settingsModelErrorUnreachable: StringResource = Res.string.settings_model_error_unreachable
    val settingsModelRejectionBaseUrl: StringResource = Res.string.settings_model_rejection_base_url
    val settingsModelRejectionDuplicateAlias: StringResource = Res.string.settings_model_rejection_duplicate_alias
    val settingsModelRejectionUnknownProvider: StringResource = Res.string.settings_model_rejection_unknown_provider
    val settingsModelRejectionContext: StringResource = Res.string.settings_model_rejection_context
    val settingsModelRejectionMaxOutput: StringResource = Res.string.settings_model_rejection_max_output
    val providerTypeOpenAiCompatible: StringResource = Res.string.provider_type_openai_compatible
    val providerTypeAnthropic: StringResource = Res.string.provider_type_anthropic

    val taskFailureMissingKey: StringResource = Res.string.task_failure_missing_key
    val taskFailureUnsupported: StringResource = Res.string.task_failure_unsupported
    val taskFailureUnauthorized: StringResource = Res.string.task_failure_unauthorized
    val taskFailureRateLimited: StringResource = Res.string.task_failure_rate_limited
    val taskFailureRequestFailed: StringResource = Res.string.task_failure_request_failed
    val taskFailureResponseUnreadable: StringResource = Res.string.task_failure_response_unreadable
    val taskFailureStashConflict: StringResource = Res.string.task_failure_stash_conflict
    val taskFailureStashReturnFailed: StringResource = Res.string.task_failure_stash_return_failed
    val taskFailureStashFailed: StringResource = Res.string.task_failure_stash_failed
    val taskFailureRestoreFailed: StringResource = Res.string.task_failure_restore_failed
    val taskFailureResponseTruncated: StringResource = Res.string.task_failure_response_truncated
    val taskFailureNoWorkspace: StringResource = Res.string.task_failure_no_workspace
    val taskStashPending: StringResource = Res.string.task_stash_pending

    val testStatusNone: StringResource = Res.string.test_status_none
    val testStatusGreen: StringResource = Res.string.test_status_green
    val testStatusRed: StringResource = Res.string.test_status_red
    val testStatusRedTruncated: StringResource = Res.string.test_status_red_truncated
    val testStatusTimeout: StringResource = Res.string.test_status_timeout
    val testStatusInfraError: StringResource = Res.string.test_status_infra_error
    val testStatusSkipped: StringResource = Res.string.test_status_skipped

    val connectionConnecting: StringResource = Res.string.connection_connecting
    val connectionReconnecting: StringResource = Res.string.connection_reconnecting
    val connectionIncompatibleClientOutdated: StringResource = Res.string.connection_incompatible_client_outdated
    val connectionIncompatibleHostOutdated: StringResource = Res.string.connection_incompatible_host_outdated
    val connectionIncompatibleMalformed: StringResource = Res.string.connection_incompatible_malformed
    val connectionClosed: StringResource = Res.string.connection_closed

    /** Читает строку в composable-контексте. */
    @Composable
    fun text(resource: StringResource): String = stringResource(resource)

    /** Читает строку с подстановками. */
    @Composable
    fun text(resource: StringResource, vararg args: Any): String = stringResource(resource, *args)
}
