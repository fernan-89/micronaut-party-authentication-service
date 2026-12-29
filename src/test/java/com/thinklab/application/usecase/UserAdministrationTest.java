package com.thinklab.application.usecase;

import com.thinklab.application.dto.request.InitiateUserRequest;
import com.thinklab.application.dto.request.UpdateUserRequest;
import com.thinklab.domain.exception.OperationForbiddenException;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.kit.domain.HashServicePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;

/** The authorisation rule of ADR-024 on the three use cases that administer users. */
@ExtendWith(MockitoExtension.class)
class UserAdministrationTest {

    @Mock
    private UserRepository users;

    @Mock
    private HashServicePort hashService;

    @Mock
    private UserCreationWriter writer;

    @Mock
    private SessionRevoker sessionRevoker;

    private static void assertForbidden(Mono<?> operation) {
        StepVerifier.create(operation).expectError(OperationForbiddenException.class).verify();
    }

    @Test
    @DisplayName("any other role is refused before anything is read or written")
    void otherRolesAreRefused() {
        UUID id = UUID.randomUUID();
        UUID organisation = UUID.randomUUID();
        InitiateUserUseCase initiate = new InitiateUserUseCase(hashService, users, writer);
        UpdateUserUseCase update = new UpdateUserUseCase(users);
        ControlUserUseCase control = new ControlUserUseCase(users, sessionRevoker);

        for (String role : List.of("OPERATOR", "REQUESTER", "VIEWER", "UNKNOWN", "admin", "")) {
            assertForbidden(initiate.execute(organisation, role, new InitiateUserRequest("Ada", "ada@thinklab.com", UserRole.VIEWER)));
            assertForbidden(update.execute(id, organisation, role, new UpdateUserRequest("Ada", UserRole.VIEWER)));
            for (ControlUserUseCase.Action action : ControlUserUseCase.Action.values()) {
                assertForbidden(control.execute(id, organisation, role, action));
            }
        }

        verifyNoInteractions(users, hashService, writer, sessionRevoker);
    }

    @Test
    @DisplayName("an administrator, a service and, with the security off, a caller without a role are allowed")
    void administratorsAreAllowed() {
        StepVerifier.create(UserAdministration.requireAdministrator("ADMIN")).verifyComplete();
        StepVerifier.create(UserAdministration.requireAdministrator("SERVICE")).verifyComplete();
        StepVerifier.create(UserAdministration.requireAdministrator(null)).verifyComplete();
    }
}
