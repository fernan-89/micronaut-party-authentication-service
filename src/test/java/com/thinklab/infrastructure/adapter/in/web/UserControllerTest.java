package com.thinklab.infrastructure.adapter.in.web;

import com.thinklab.application.dto.request.InitiateUserRequest;
import com.thinklab.application.dto.request.UpdateUserRequest;
import com.thinklab.application.dto.response.UserResponse;
import com.thinklab.application.usecase.ControlUserUseCase;
import com.thinklab.application.usecase.InitiateUserUseCase;
import com.thinklab.application.usecase.RetrieveUserUseCase;
import com.thinklab.application.usecase.RetrieveUsersUseCase;
import com.thinklab.application.usecase.UpdateUserUseCase;
import com.thinklab.domain.exception.InvalidUserStatusException;
import com.thinklab.domain.exception.UserNotFoundException;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    private static final String TENANT = UUID.randomUUID().toString();

    private static final String EXECUTOR = "iam-admin";

    private static final String ROLE = "ADMIN";

    @Mock private InitiateUserUseCase initiateUserUseCase;
    @Mock private RetrieveUserUseCase retrieveUserUseCase;
    @Mock private RetrieveUsersUseCase retrieveUsersUseCase;
    @Mock private UpdateUserUseCase updateUserUseCase;
    @Mock private ControlUserUseCase controlUserUseCase;

    @InjectMocks private UserController controller;

    private UUID organisationId;
    private UUID userId;
    private UserResponse sample;

    @BeforeEach
    void setUp() {
        organisationId = UUID.randomUUID();
        userId = UUID.randomUUID();
        sample = new UserResponse(userId, organisationId, "Ada Lovelace", "ada@thinklab.com", "OPERATOR", "PENDING",
                Instant.now(), Instant.now());
    }

    @Test
    @DisplayName("initiate returns 201 Created and scopes the user to the tenant header")
    void initiate() {
        InitiateUserRequest request = new InitiateUserRequest("Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR);
        when(initiateUserUseCase.execute(organisationId, ROLE, request)).thenReturn(Mono.just(sample));

        StepVerifier.create(controller.initiate(organisationId.toString(), EXECUTOR, ROLE, request))
                .assertNext(response -> {
                    assertEquals(HttpStatus.CREATED, response.getStatus());
                    assertEquals(userId, response.body().id());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("initiate rejects a malformed tenant header before reaching the use case")
    void initiateMalformedTenant() {
        InitiateUserRequest request = new InitiateUserRequest("n", "e@e.com", UserRole.VIEWER);

        assertThrows(IllegalArgumentException.class, () -> controller.initiate("not-a-uuid", EXECUTOR, ROLE, request));
    }

    @Test
    @DisplayName("initiate propagates a domain error from the use case")
    void initiatePropagatesError() {
        when(initiateUserUseCase.execute(any(), any(), any())).thenReturn(Mono.error(new UserNotFoundException("boom")));

        StepVerifier.create(controller.initiate(organisationId.toString(), EXECUTOR, ROLE, new InitiateUserRequest("n", "e@e.com", UserRole.VIEWER)))
                .expectError(UserNotFoundException.class)
                .verify();
    }

    @Test
    @DisplayName("retrieveById returns 200 OK")
    void retrieveById() {
        when(retrieveUserUseCase.execute(userId, UUID.fromString(TENANT))).thenReturn(Mono.just(sample));

        StepVerifier.create(controller.retrieveById(userId, TENANT))
                .assertNext(response -> {
                    assertEquals(HttpStatus.OK, response.getStatus());
                    assertEquals("Ada Lovelace", response.body().fullName());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("retrieveById surfaces not-found")
    void retrieveByIdNotFound() {
        when(retrieveUserUseCase.execute(userId, UUID.fromString(TENANT))).thenReturn(Mono.error(new UserNotFoundException(userId)));

        StepVerifier.create(controller.retrieveById(userId, TENANT)).expectError(UserNotFoundException.class).verify();
    }

    @Test
    @DisplayName("retrieveAll scopes by tenant with and without a status filter")
    void retrieveAll() {
        when(retrieveUsersUseCase.execute(organisationId, UserStatus.ACTIVE, PageRequest.first())).thenReturn(Mono.just(new Page<>(List.of(sample), null)));
        when(retrieveUsersUseCase.execute(organisationId, null, PageRequest.first())).thenReturn(Mono.just(new Page<>(List.of(sample, sample), null)));

        StepVerifier.create(controller.retrieveAll(HttpRequest.GET("/"), organisationId.toString(), UserStatus.ACTIVE, null, null).map(HttpResponse::body)).expectNext(List.of(sample)).verifyComplete();
        StepVerifier.create(controller.retrieveAll(HttpRequest.GET("/"), organisationId.toString(), null, null, null).map(HttpResponse::body)).assertNext(list -> assertEquals(2, list.size())).verifyComplete();
    }

    @Test
    @DisplayName("retrieveAll rejects a malformed tenant header")
    void retrieveAllMalformedTenant() {
        StepVerifier.create(controller.retrieveAll(HttpRequest.GET("/"), "nope", null, null, null).map(HttpResponse::body)).expectError(IllegalArgumentException.class).verify();
    }

    @Test
    @DisplayName("update returns 204 No Content")
    void update() {
        UpdateUserRequest request = new UpdateUserRequest("Ada L.", UserRole.ADMIN);
        when(updateUserUseCase.execute(userId, UUID.fromString(TENANT), ROLE, request)).thenReturn(Mono.empty());

        StepVerifier.create(controller.update(userId, TENANT, EXECUTOR, ROLE, request))
                .assertNext(response -> assertEquals(HttpStatus.NO_CONTENT, response.getStatus()))
                .verifyComplete();
    }

    @Test
    @DisplayName("each control endpoint dispatches its action and returns 204")
    void controlEndpoints() {
        when(controlUserUseCase.execute(eq(userId), eq(UUID.fromString(TENANT)), eq(ROLE), any(ControlUserUseCase.Action.class))).thenReturn(Mono.empty());

        StepVerifier.create(controller.controlActivate(userId, TENANT, EXECUTOR, ROLE))
                .assertNext(r -> assertEquals(HttpStatus.NO_CONTENT, r.getStatus())).verifyComplete();
        StepVerifier.create(controller.controlSuspend(userId, TENANT, EXECUTOR, ROLE))
                .assertNext(r -> assertEquals(HttpStatus.NO_CONTENT, r.getStatus())).verifyComplete();
        StepVerifier.create(controller.controlDeactivate(userId, TENANT, EXECUTOR, ROLE))
                .assertNext(r -> assertEquals(HttpStatus.NO_CONTENT, r.getStatus())).verifyComplete();

        verify(controlUserUseCase).execute(userId, UUID.fromString(TENANT), ROLE, ControlUserUseCase.Action.ACTIVATE);
        verify(controlUserUseCase).execute(userId, UUID.fromString(TENANT), ROLE, ControlUserUseCase.Action.SUSPEND);
        verify(controlUserUseCase).execute(userId, UUID.fromString(TENANT), ROLE, ControlUserUseCase.Action.DEACTIVATE);
    }

    @Test
    @DisplayName("a control endpoint surfaces an illegal transition")
    void controlIllegal() {
        when(controlUserUseCase.execute(userId, UUID.fromString(TENANT), ROLE, ControlUserUseCase.Action.SUSPEND))
                .thenReturn(Mono.error(new InvalidUserStatusException("illegal")));

        StepVerifier.create(controller.controlSuspend(userId, TENANT, EXECUTOR, ROLE)).expectError(InvalidUserStatusException.class).verify();
    }
}
