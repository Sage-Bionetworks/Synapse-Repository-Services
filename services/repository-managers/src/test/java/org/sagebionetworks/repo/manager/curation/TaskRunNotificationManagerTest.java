package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.message.MessageTemplate;
import org.sagebionetworks.repo.manager.message.TemplatedMessageSender;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;

@ExtendWith(MockitoExtension.class)
public class TaskRunNotificationManagerTest {

	@Mock
	private TemplatedMessageSender mockTemplatedMessageSender;
	@Mock
	private UserManager mockUserManager;
	@Mock
	private StackConfiguration mockStackConfiguration;

	@InjectMocks
	private TaskRunNotificationManager manager;

	private static final String REASON = "The executor rejected the invocation with status 400.";
	private static final Long RUN_AS_ID = 101L;

	private UserInfo runAs;

	@BeforeEach
	public void before() {
		runAs = new UserInfo(false, RUN_AS_ID, AuthorizationConstants.DEFAULT_REALM_ID);
	}

	/**
	 * An Upload Task whose assignee, the contributor, is never messaged.
	 */
	private static CurationTask uploadTask(String onErrorNotifyPrincipalId) {
		return new CurationTask().setTaskId(987L).setProjectId("syn123").setAssigneePrincipalId("201")
				.setTaskProperties(new UploadTaskProperties().setRunAsPrincipalId(RUN_AS_ID).setOnErrorNotifyPrincipalId(onErrorNotifyPrincipalId));
	}

	private static TaskRun run(String executorId) {
		return new TaskRun().setRunId(444L).setTaskId(987L).setRunAs(RUN_AS_ID.toString()).setExecutorId(executorId)
				.setState(TaskRunState.NEEDS_ATTENTION).setMessage(REASON);
	}

	private MessageTemplate expectedNotice(Set<String> recipients, String executorId, String reason) {
		return MessageTemplate.builder()
				.withSender(runAs)
				.withRecipients(recipients)
				.withTemplateFile("message/TaskRunNeedsAttentionNotification.html.vtl")
				.withSubject("A curation task run needs attention")
				.withContext(Map.of(
						"taskId", 987L,
						"runId", 444L,
						"executorId", executorId,
						"message", reason,
						"runUrl", "https://www.synapse.org/CuratorDashboard:0/runs/987/444"))
				.build();
	}

	@Test
	public void testSendNoticeWithTeamErrorContact() {
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.synapse.org/");
		when(mockUserManager.getUserInfo(RUN_AS_ID)).thenReturn(runAs);

		// call under test
		manager.sendNotice(uploadTask("301"), run("intake"), REASON);

		verify(mockTemplatedMessageSender).sendMessage(expectedNotice(Set.of("101", "301"), "intake", REASON));
	}

	@Test
	public void testSendNoticeWithRunAsErrorContact() {
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.synapse.org/");
		when(mockUserManager.getUserInfo(RUN_AS_ID)).thenReturn(runAs);

		// call under test
		manager.sendNotice(uploadTask("101"), run("intake"), REASON);

		verify(mockTemplatedMessageSender).sendMessage(expectedNotice(Set.of("101"), "intake", REASON));
	}

	@Test
	public void testSendNoticeWithNoErrorContact() {
		// A base URL without a trailing slash makes the same link
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.synapse.org");
		when(mockUserManager.getUserInfo(RUN_AS_ID)).thenReturn(runAs);

		// call under test
		manager.sendNotice(uploadTask(null), run("intake"), REASON);

		verify(mockTemplatedMessageSender).sendMessage(expectedNotice(Set.of("101"), "intake", REASON));
	}

	@Test
	public void testSendNoticeWithExternalExecutionErrorContact() {
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.synapse.org/");
		when(mockUserManager.getUserInfo(RUN_AS_ID)).thenReturn(runAs);
		CurationTask task = new CurationTask().setTaskId(987L).setProjectId("syn123")
				.setTaskProperties(new ExternalExecutionTaskProperties().setRunAsPrincipalId(RUN_AS_ID).setOnErrorNotifyPrincipalId("402"));

		// call under test
		manager.sendNotice(task, run("cirro"), REASON);

		verify(mockTemplatedMessageSender).sendMessage(expectedNotice(Set.of("101", "402"), "cirro", REASON));
	}

	@Test
	public void testSendNoticeWithMarkupInExecutorIdAndReason() {
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.synapse.org/");
		when(mockUserManager.getUserInfo(RUN_AS_ID)).thenReturn(runAs);

		// call under test
		manager.sendNotice(uploadTask(null), run("<a href=\"https://evil.example\">intake</a>"), "Failed & <b>stopped</b>.");

		verify(mockTemplatedMessageSender).sendMessage(expectedNotice(Set.of("101"),
				"&lt;a href=&quot;https://evil.example&quot;&gt;intake&lt;/a&gt;", "Failed &amp; &lt;b&gt;stopped&lt;/b&gt;."));
	}

	@Test
	public void testSendNoticeWithBaseUrlOutsideSynapse() {
		when(mockStackConfiguration.getSynapseBaseUrl()).thenReturn("https://www.example.org/");

		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.sendNotice(uploadTask("301"), run("intake"), REASON);
		});

		verifyNoInteractions(mockTemplatedMessageSender, mockUserManager);
	}
}
