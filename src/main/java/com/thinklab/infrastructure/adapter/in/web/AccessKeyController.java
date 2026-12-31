package com.thinklab.infrastructure.adapter.in.web;

import com.thinklab.application.dto.request.AccessKeyTokenRequest;
import com.thinklab.application.dto.request.InitiateAccessKeyRequest;
import com.thinklab.application.dto.response.AccessKeyResponse;
import com.thinklab.application.dto.response.CreatedAccessKeyResponse;
import com.thinklab.application.dto.response.SessionResponse;
import com.thinklab.application.usecase.AccessKeyUseCase;
import com.thinklab.application.usecase.ExchangeAccessKeyUseCase;
import com.thinklab.application.usecase.InitiateAccessKeyUseCase;
import com.thinklab.kit.page.PageRequest;
import com.thinklab.kit.web.PageResponse;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * The access keys (ADR-025). {@code token/access-key} is internal, like {@code token/service}: the platform gateway denies everything under
 * {@code token}, so a key is only worth something at the service that exchanges it.
 */
@Controller("/party-authentication/v1")
public class AccessKeyController {

    private static final Logger log = LoggerFactory.getLogger(AccessKeyController.class);
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String EXECUTOR_HEADER = "X-Executor";
    private static final String ROLE_HEADER = "X-Role";
    private static final String NO_STORE = "no-store";

    private final InitiateAccessKeyUseCase initiateAccessKeyUseCase;
    private final AccessKeyUseCase accessKeyUseCase;
    private final ExchangeAccessKeyUseCase exchangeAccessKeyUseCase;

    public AccessKeyController(InitiateAccessKeyUseCase initiateAccessKeyUseCase, AccessKeyUseCase accessKeyUseCase, ExchangeAccessKeyUseCase exchangeAccessKeyUseCase) {
        this.initiateAccessKeyUseCase = initiateAccessKeyUseCase;
        this.accessKeyUseCase = accessKeyUseCase;
        this.exchangeAccessKeyUseCase = exchangeAccessKeyUseCase;
    }

    /** Behavior Qualifier: {@code access-key/initiate}. The key is of whoever asks, and this answer is the only place where it shows. */
    @Post("/access-key/initiate")
    public Mono<HttpResponse<CreatedAccessKeyResponse>> initiate(
            @Header(TENANT_HEADER) @NotBlank String tenantId,
            @Header(EXECUTOR_HEADER) @NotBlank String executor,
            @Body @Valid InitiateAccessKeyRequest request
    ) {
        log.info("[ACTION: INITIATE_ACCESS_KEY] [EXECUTOR: {}] for organisation {}", executor, tenantId);
        return Mono.defer(() -> initiateAccessKeyUseCase.execute(UUID.fromString(tenantId), UUID.fromString(executor), request.name()))
                .map(created -> HttpResponse.created(created).header(HttpHeaders.CACHE_CONTROL, NO_STORE));
    }

    /** Behavior Qualifier: {@code access-key/retrieve}. The caller's keys, or those of {@code userId} for an administrator, in parts (kit ADR-018). */
    @Get("/access-key/retrieve")
    public Mono<HttpResponse<List<AccessKeyResponse>>> retrieveAll(
            HttpRequest<?> request,
            @Header(TENANT_HEADER) @NotBlank String tenantId,
            @Header(EXECUTOR_HEADER) @NotBlank String executor,
            @Header(ROLE_HEADER) @Nullable String role,
            @QueryValue @Nullable UUID userId,
            @QueryValue @Nullable Integer limit,
            @QueryValue @Nullable String cursor
    ) {
        return Mono.defer(() -> accessKeyUseCase.retrieveAll(UUID.fromString(tenantId), executor, role, userId, PageRequest.of(limit, cursor)))
                .map(page -> PageResponse.of(request, page));
    }

    @Get("/access-key/{id}/retrieve")
    public Mono<HttpResponse<AccessKeyResponse>> retrieveById(
            @PathVariable UUID id,
            @Header(TENANT_HEADER) @NotBlank String tenantId,
            @Header(EXECUTOR_HEADER) @NotBlank String executor,
            @Header(ROLE_HEADER) @Nullable String role
    ) {
        return Mono.defer(() -> accessKeyUseCase.retrieve(id, UUID.fromString(tenantId), executor, role)).map(HttpResponse::ok);
    }

    /** Behavior Qualifier: {@code access-key/control/revoke}. Terminal: a cancelled key does not come back. */
    @Put("/access-key/{id}/control/revoke")
    public Mono<HttpResponse<Void>> revoke(
            @PathVariable UUID id,
            @Header(TENANT_HEADER) @NotBlank String tenantId,
            @Header(EXECUTOR_HEADER) @NotBlank String executor,
            @Header(ROLE_HEADER) @Nullable String role
    ) {
        log.info("[ACTION: REVOKE_ACCESS_KEY] [ID: {}] [EXECUTOR: {}]", id, executor);
        return Mono.defer(() -> accessKeyUseCase.revoke(id, UUID.fromString(tenantId), executor, role))
                .then(Mono.just(HttpResponse.<Void>noContent()));
    }

    @Post("/token/access-key")
    public Mono<HttpResponse<SessionResponse>> token(@Body @Valid AccessKeyTokenRequest request) {
        return exchangeAccessKeyUseCase.execute(request.accessKey())
                .map(session -> HttpResponse.ok(session).header(HttpHeaders.CACHE_CONTROL, NO_STORE));
    }
}
