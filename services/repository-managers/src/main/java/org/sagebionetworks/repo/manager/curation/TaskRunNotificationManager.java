package org.sagebionetworks.repo.manager.curation;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.Strings;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.EmailUtils;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.message.MessageTemplate;
import org.sagebionetworks.repo.manager.message.TemplatedMessageSender;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

/**
 * Tells the people responsible for a curation task's run that the run needs attention.
 */
@Service
public class TaskRunNotificationManager {

	static final String NEEDS_ATTENTION_TEMPLATE = "message/TaskRunNeedsAttentionNotification.html.vtl";
	static final String NEEDS_ATTENTION_SUBJECT = "A curation task run needs attention";

	private final TemplatedMessageSender templatedMessageSender;
	private final UserManager userManager;
	private final StackConfiguration stackConfiguration;

	public TaskRunNotificationManager(TemplatedMessageSender templatedMessageSender, UserManager userManager,
			StackConfiguration stackConfiguration) {
		this.templatedMessageSender = templatedMessageSender;
		this.userManager = userManager;
		this.stackConfiguration = stackConfiguration;
	}

	/**
	 * Messages the run's run-as user and the task's onErrorNotifyPrincipalId, a user or a team, once each, with the
	 * reason. The run-as user sends the message, so Synapse's rules on whom a user may message apply; the task's
	 * assignee, the contributor of an Upload Task, is not messaged.
	 */
	@WriteTransaction
	public void sendNotice(CurationTask task, TaskRun run, String reason) {
		Set<String> recipients = new LinkedHashSet<>();
		recipients.add(run.getRunAs());
		String errorContact = getErrorContact(task);
		if (errorContact != null) {
			recipients.add(errorContact);
		}
		// The template is HTML, and ACT names the executor in free text
		Map<String, Object> context = Map.of(
				"taskId", task.getTaskId(),
				"runId", run.getRunId(),
				"executorId", HtmlUtils.htmlEscape(run.getExecutorId()),
				"message", HtmlUtils.htmlEscape(reason),
				"runUrl", runUrl(task.getTaskId(), run.getRunId()));
		templatedMessageSender.sendMessage(MessageTemplate.builder()
				.withSender(userManager.getUserInfo(Long.valueOf(run.getRunAs())))
				.withRecipients(recipients)
				.withTemplateFile(NEEDS_ATTENTION_TEMPLATE)
				.withSubject(NEEDS_ATTENTION_SUBJECT)
				.withContext(context)
				.build());
	}

	private static String getErrorContact(CurationTask task) {
		return switch (task.getTaskProperties()) {
			case UploadTaskProperties upload -> upload.getOnErrorNotifyPrincipalId();
			case ExternalExecutionTaskProperties external -> external.getOnErrorNotifyPrincipalId();
			default -> null;
		};
	}

	/**
	 * The run's page on the Curator Dashboard. Composed here rather than in the template so that the portal's base URL
	 * stays configurable.
	 */
	String runUrl(Long taskId, Long runId) {
		String url = Strings.CS.removeEnd(stackConfiguration.getSynapseBaseUrl(), "/") + "/CuratorDashboard:0/runs/" + taskId + "/" + runId;
		EmailUtils.validateSynapsePortalHost(url);
		return url;
	}
}
