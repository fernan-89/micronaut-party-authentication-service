package com.thinklab.application.usecase;

import com.thinklab.application.dto.request.InitiateUserRequest;
import com.thinklab.application.dto.request.UpdateUserRequest;
import com.thinklab.domain.exception.DuplicateUserException;
import com.thinklab.domain.exception.InvalidUserStatusException;
import com.thinklab.domain.exception.UserNotFoundException;
import com.thinklab.domain.model.User;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.kit.domain.HashServicePort;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserUseCaseTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private HashServicePort hashServicePort;

    @Mock
    private UserCreationWriter userCreationWriter;

    private UUID userId;
    private UUID organisationId;
    private User user;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        organisationId = UUID.randomUUID();
        user = User.createNew(userId, organisationId, "Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR);
    }

    @Test
    void testInitiateUserUseCase() {
        InitiateUserUseCase useCase = new InitiateUserUseCase(hashServicePort, userRepository, userCreationWriter);
        InitiateUserRequest request = new InitiateUserRequest("Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR);

        when(userRepository.existsByOrganisationIdAndEmail(organisationId, "ada@thinklab.com")).thenReturn(Mono.just(false));
        when(hashServicePort.generateSovereignId("user-creation")).thenReturn(Mono.just(userId));
        when(userCreationWriter.createAndPublish(any(User.class))).thenReturn(Mono.just(user));

        StepVerifier.create(useCase.execute(organisationId, null, request))
                .assertNext(res -> {
                    assertEquals(userId, res.id());
                    assertEquals("Ada Lovelace", res.fullName());
                })
                .verifyComplete();
    }

    @Test
    void testInitiateUserUseCaseRejectsDuplicateEmail() {
        InitiateUserUseCase useCase = new InitiateUserUseCase(hashServicePort, userRepository, userCreationWriter);
        InitiateUserRequest request = new InitiateUserRequest("Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR);

        when(userRepository.existsByOrganisationIdAndEmail(organisationId, "ada@thinklab.com")).thenReturn(Mono.just(true));

        StepVerifier.create(useCase.execute(organisationId, null, request))
                .expectError(DuplicateUserException.class)
                .verify();
    }

    @Test
    void testRetrieveUserUseCaseSuccess() {
        RetrieveUserUseCase useCase = new RetrieveUserUseCase(userRepository);
        when(userRepository.findById(userId, organisationId)).thenReturn(Mono.just(user));

        StepVerifier.create(useCase.execute(userId, organisationId))
                .assertNext(res -> assertEquals("Ada Lovelace", res.fullName()))
                .verifyComplete();
    }

    @Test
    void testRetrieveUserUseCaseNotFound() {
        RetrieveUserUseCase useCase = new RetrieveUserUseCase(userRepository);
        when(userRepository.findById(userId, organisationId)).thenReturn(Mono.empty());

        StepVerifier.create(useCase.execute(userId, organisationId))
                .expectError(UserNotFoundException.class)
                .verify();
    }

    @Test
    void testRetrieveUsersUseCase() {
        RetrieveUsersUseCase useCase = new RetrieveUsersUseCase(userRepository);
        when(userRepository.findAllByOrganisationId(organisationId, null, PageRequest.first())).thenReturn(Mono.just(new Page<>(List.of(user), null)));

        StepVerifier.create(useCase.execute(organisationId, null, PageRequest.first()).flatMapIterable(Page::items))
                .assertNext(res -> assertEquals("Ada Lovelace", res.fullName()))
                .verifyComplete();
    }

    @Test
    void testUpdateUserUseCase() {
        UpdateUserUseCase useCase = new UpdateUserUseCase(userRepository);
        UpdateUserRequest request = new UpdateUserRequest("Ada L.", UserRole.ADMIN);
        when(userRepository.findById(userId, organisationId)).thenReturn(Mono.just(user));
        when(userRepository.updateBasicInfo(userId, "Ada L.", UserRole.ADMIN)).thenReturn(Mono.empty());

        StepVerifier.create(useCase.execute(userId, organisationId, null, request))
                .verifyComplete();
    }

    @Test
    void testControlUserUseCaseActivate() {
        ControlUserUseCase useCase = new ControlUserUseCase(userRepository, noopRevoker());
        when(userRepository.findById(userId, organisationId)).thenReturn(Mono.just(user));
        when(userRepository.updateStatus(userId, UserStatus.ACTIVE)).thenReturn(Mono.empty());

        StepVerifier.create(useCase.execute(userId, organisationId, null, ControlUserUseCase.Action.ACTIVATE))
                .verifyComplete();
    }

    @Test
    void testControlUserUseCaseRejectsIllegalTransition() {
        ControlUserUseCase useCase = new ControlUserUseCase(userRepository, noopRevoker());
        user.activate();
        user.deactivate();
        when(userRepository.findById(userId, organisationId)).thenReturn(Mono.just(user));

        StepVerifier.create(useCase.execute(userId, organisationId, null, ControlUserUseCase.Action.ACTIVATE))
                .expectError(InvalidUserStatusException.class)
                .verify();
    }

    private static SessionRevoker noopRevoker() {
        SessionRevoker revoker = org.mockito.Mockito.mock(SessionRevoker.class);
        org.mockito.Mockito.lenient().when(revoker.revokeAllOf(org.mockito.ArgumentMatchers.any())).thenReturn(reactor.core.publisher.Mono.empty());
        return revoker;
    }

    @Test
    void anotherTenantsUserIsTheSameAsNone() {
        UUID other = UUID.randomUUID();
        when(userRepository.findById(userId, other)).thenReturn(Mono.empty());

        StepVerifier.create(new RetrieveUserUseCase(userRepository).execute(userId, other)).expectError(UserNotFoundException.class).verify();
        StepVerifier.create(new UpdateUserUseCase(userRepository).execute(userId, other, null, new UpdateUserRequest("x", UserRole.ADMIN))).expectError(UserNotFoundException.class).verify();
        StepVerifier.create(new ControlUserUseCase(userRepository, noopRevoker()).execute(userId, other, null, ControlUserUseCase.Action.SUSPEND)).expectError(UserNotFoundException.class).verify();

        org.mockito.Mockito.verifyNoMoreInteractions(userRepository);
    }
}
