package com.nexus.api.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimitExceededException;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AssistantServiceTest {

    private final UUID projectId = UUID.randomUUID();
    private final UUID caller = UUID.randomUUID();
    private final ChatModel model = mock(ChatModel.class);
    private final ProjectAccessService projects = mock(ProjectAccessService.class);
    private final AssistantToolExecutor executor = mock(AssistantToolExecutor.class);
    private final AssistantRecorder recorder = mock(AssistantRecorder.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private AssistantService service;

    @BeforeEach
    void setUp() {
        RateLimiterFactory factory = mock(RateLimiterFactory.class);
        when(factory.tokenBucket(eq("assistant"), any(Long.class), any(Double.class))).thenReturn(limiter);
        when(limiter.tryAcquire(anyString())).thenReturn(RateLimitDecision.allow(5));
        when(projects.refForMember(projectId, caller)).thenReturn(new ProjectRef(projectId, UUID.randomUUID(), "AST",
                false));
        when(model.provider()).thenReturn("ollama");
        when(executor.available()).thenReturn(com.nexus.api.ai.domain.model.AssistantTool.all());
        service = new AssistantService(model, projects, executor, recorder, new SimpleMeterRegistry(), factory, 10,
                0.1, 1, 4, 8, 512);
    }

    @AfterEach
    void clearTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private static ChatResult text(String content) {
        return new ChatResult(new ChatMessage(ChatMessage.Role.ASSISTANT, content, List.of(), null), "m",
                new ChatResult.Usage(1, 1), Duration.ZERO);
    }

    @Test
    void refusesToRunInsideATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        assertThatThrownBy(() -> service.ask(projectId, caller, "q")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(model, projects);
    }

    @Test
    void accessIsCheckedBeforeAnythingElse() {
        UUID invisible = UUID.randomUUID();
        when(projects.refForMember(invisible, caller)).thenThrow(new ProjectAccessDeniedException());

        assertThatThrownBy(() -> service.ask(invisible, caller, "q")).isInstanceOf(ProjectAccessDeniedException.class);
        verifyNoInteractions(limiter, recorder);
        verify(model, never()).chat(any());
    }

    @Test
    void disabledIsRefusedBeforeSpendingTheBudget() {
        when(model.provider()).thenReturn("none");

        assertThatThrownBy(() -> service.ask(projectId, caller, "q")).isInstanceOf(AiDisabledException.class);
        verifyNoInteractions(limiter, recorder);
    }

    @Test
    void overBudgetIs429WithoutCallingTheModel() {
        when(limiter.tryAcquire(caller.toString())).thenReturn(RateLimitDecision.refuse(Duration.ofSeconds(7)));

        assertThatThrownBy(() -> service.ask(projectId, caller, "q")).isInstanceOf(RateLimitExceededException.class);
        verify(model, never()).chat(any());
        verifyNoInteractions(recorder);
    }

    @Test
    void allSlotsTakenIsBusyAndASlotIsFreedAfterwards() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(model.chat(any())).thenAnswer(i -> {
            inside.countDown();
            release.await(5, TimeUnit.SECONDS);
            return text("slow");
        });
        CompletableFuture<AssistantAnswer> first = CompletableFuture.supplyAsync(() -> service.ask(projectId, caller,
                "q"));
        assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> service.ask(projectId, caller, "q")).isInstanceOf(AiBusyException.class);

        release.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS).answer()).isEqualTo("slow");
        when(model.chat(any())).thenReturn(text("again"));
        assertThat(service.ask(projectId, caller, "q").answer()).isEqualTo("again");
    }

    @Test
    void aFailingProviderFreesItsSlotAndIsRecordedWithItsReason() {
        when(model.chat(any())).thenThrow(new AiUnavailableException("timeout", null));

        assertThatThrownBy(() -> service.ask(projectId, caller, "q")).isInstanceOf(AiUnavailableException.class);
        verify(recorder).answered(any(), eq(0), eq("timeout"));

        org.mockito.Mockito.doReturn(text("ok now")).when(model).chat(any());
        assertThat(service.ask(projectId, caller, "q").answer()).isEqualTo("ok now");   // the only slot came back
    }

    @Test
    void anEmptyReplyIsNoAnswer() {
        when(model.chat(any())).thenReturn(text("   "));

        AssistantAnswer answer = service.ask(projectId, caller, "q");

        assertThat(answer.outcome()).isEqualTo("no_answer");
        assertThat(answer.answer()).isEqualTo(AssistantService.NO_ANSWER);
        verify(recorder).answered(any(), anyInt(), eq("no_answer"));
    }
}
