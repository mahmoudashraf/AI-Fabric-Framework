package com.ai.fabric.platform.backend.aiworkspace.service;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.config.PlatformAIWorkspaceProperties;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.util.Locale;

/** The installer owns one wildcard route on its verified same-server ingress. */
@Service
public class SelfHostedEngageIngress {
    private final InstallationProperties installation;
    private final PlatformAIWorkspaceProperties workspace;

    public SelfHostedEngageIngress(InstallationProperties installation, PlatformAIWorkspaceProperties workspace) {
        this.installation = installation;
        this.workspace = workspace;
    }

    public boolean owns(String hostname) {
        if (!installation.selfHosted() || hostname == null || installation.getEngageIngressAddress() == null
            || installation.getEngageIngressAddress().isBlank() || workspace.standaloneShellBaseUrl() == null) return false;
        String suffix = "." + workspace.standaloneBaseDomain();
        String normalized = hostname.toLowerCase(Locale.ROOT);
        return normalized.endsWith(suffix) && normalized.substring(0, normalized.length() - suffix.length())
            .matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    }

    public boolean accepts(String hostname, InetAddress address) {
        if (!owns(hostname)) return false;
        String configured = installation.getEngageIngressAddress();
        // A server-owned literal, never a customer hostname or unrestricted private-network allowlist.
        if (configured.indexOf(':') >= 0 ? !configured.matches("[0-9a-fA-F:]+")
            : !configured.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}")) return false;
        try {
            InetAddress approved = InetAddress.getByName(configured);
            return !approved.isAnyLocalAddress() && !approved.isLoopbackAddress() && !approved.isLinkLocalAddress()
                && !approved.isMulticastAddress() && approved.equals(address);
        } catch (Exception invalid) { return false; }
    }
}
