package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.model.RenameDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentAssignmentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.PublicApiDeploymentRepository;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.repository.PlatformUserRepository;
import com.ai.fabric.platform.backend.security.service.PlatformCustomerAccessService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DeploymentNameServiceTest {
    private final DeploymentRepository repository = mock(DeploymentRepository.class);
    private final PlatformCustomerAccessService customers = mock(PlatformCustomerAccessService.class);
    private final PlatformAuditService audit = mock(PlatformAuditService.class);
    private final DeploymentAccessService access = new DeploymentAccessService(
        mock(DeploymentAssignmentRepository.class), mock(PublicApiDeploymentRepository.class),
        mock(PlatformUserRepository.class), customers);
    private final DeploymentNameService service = new DeploymentNameService(repository, access, audit);

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void authorizedRenameIsNarrowAuditedAndPreservesIdentityAndReleaseState() {
        signIn(PlatformRole.PLATFORM_ADMIN);
        var deployment = deployment();
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment));
        var result = service.rename("dep-owned", new RenameDeploymentRequest("  Vega Investments  "));
        assertThat(result).isEqualTo(new DeploymentNameService.Name("dep-owned", "Vega Investments"));
        verify(repository).updateName(eq("dep-owned"), eq("Vega Investments"), any());
        verify(repository, never()).save(any());
        verify(audit).record("DEPLOYMENT_RENAMED", "DEPLOYMENT", "dep-owned",
            Map.of("deploymentId", "dep-owned", "previousName", "Previous name", "name", "Vega Investments"));
        assertThat(deployment.getCustomerId()).isEqualTo("cus-owned");
        assertThat(deployment.getTenantId()).isEqualTo("ten-owned");
        assertThat(deployment.getActiveVersionId()).isEqualTo("ver-live");
        assertThat(deployment.getActiveDraftId()).isEqualTo("drf-owned");
        assertThat(deployment.getRuntimeBaseUrl()).isEqualTo("https://runtime.example.test");
        assertThat(deployment.getStatus()).isEqualTo("ACTIVE");
    }

    @Test void sameNameIsIdempotent() {
        signIn(PlatformRole.PLATFORM_ADMIN);
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment()));
        service.rename("dep-owned", new RenameDeploymentRequest("Previous name"));
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    @Test void missingBrainDoesNotWrite() {
        signIn(PlatformRole.PLATFORM_ADMIN);
        assertStatus(() -> service.rename("missing", new RenameDeploymentRequest("Vega")), HttpStatus.NOT_FOUND);
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    @Test void anonymousCannotRenameKnownBrain() {
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment()));
        assertStatus(() -> service.rename("dep-owned", new RenameDeploymentRequest("Vega")), HttpStatus.NOT_FOUND);
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    @Test void foreignCustomerCannotRenameKnownBrain() {
        signIn(PlatformRole.CUSTOMER_ADMIN);
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment()));
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(customers).requireDeploymentCustomerAccess("cus-owned");
        assertStatus(() -> service.rename("dep-owned", new RenameDeploymentRequest("Vega")), HttpStatus.NOT_FOUND);
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    @Test void publicApiClientCannotRenameEvenWithReadAccess() {
        signIn(PlatformRole.PUBLIC_API_CLIENT);
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment()));
        assertStatus(() -> service.rename("dep-owned", new RenameDeploymentRequest("Vega")), HttpStatus.NOT_FOUND);
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    @Test void invalidNamesAreRejectedWithoutWrites() {
        signIn(PlatformRole.PLATFORM_ADMIN);
        when(repository.findByIdForUpdate("dep-owned")).thenReturn(Optional.of(deployment()));
        for (String name : List.of(" ", "x", "x".repeat(256)))
            assertStatus(() -> service.rename("dep-owned", new RenameDeploymentRequest(name)), HttpStatus.BAD_REQUEST);
        assertStatus(() -> service.rename("dep-owned", null), HttpStatus.BAD_REQUEST);
        verify(repository, never()).updateName(anyString(), anyString(), any());
        verifyNoInteractions(audit);
    }

    private static void signIn(PlatformRole role) {
        var principal = new PlatformPrincipal("test@example.test", role, "Test", "SESSION");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            principal, null, List.of(new SimpleGrantedAuthority(role.authority()))));
    }

    private static void assertStatus(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode()).isEqualTo(status));
    }

    private static DeploymentEntity deployment() {
        var deployment = new DeploymentEntity();
        deployment.setId("dep-owned"); deployment.setName("Previous name");
        deployment.setCustomerId("cus-owned"); deployment.setTenantId("ten-owned");
        deployment.setActiveVersionId("ver-live"); deployment.setActiveDraftId("drf-owned");
        deployment.setStatus("ACTIVE"); deployment.setRuntimeBaseUrl("https://runtime.example.test");
        return deployment;
    }
}
