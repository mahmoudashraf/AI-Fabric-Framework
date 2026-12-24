package com.ai.fabric.runtime.auth;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Shared read/write defaults for auth payloads. Never register application modules on this mapper. */
final class RuntimeAuthJson {
    private RuntimeAuthJson() { }

    static final ObjectMapper MAPPER = new ObjectMapper();
}
