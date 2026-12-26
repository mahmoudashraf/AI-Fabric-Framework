package com.produs.review;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;

/** Use the real ProdUS receiver with a synthetic owner-approved grant, no DB or signing keys. */
public final class ReviewGrantExchange {
    public static void main(String[] args) throws Exception {
        var dir = Path.of(args[0]);
        var request = ReviewJson.object(Files.readAllBytes(dir.resolve("authorize.json")));
        var grants = mock(ReviewGrants.class);
        var db = mock(JdbcTemplate.class);
        var app = new ReviewOutputs(grants, null, db);
        var responses = new LinkedHashMap<String, Map<String, Object>>();
        var approval = mock(ReviewGrants.Grant.class);
        when(approval.specialistId()).thenReturn("repository-review");
        when(approval.bindingId()).thenReturn("reviews");
        when(approval.applicationSubject()).thenReturn("app:review");
        when(approval.grantRef()).thenReturn("grant");
        when(approval.snapshotRef()).thenReturn("snapshot");
        when(approval.expiresAt()).thenReturn(System.currentTimeMillis() + 120000);
        when(grants.authorized(request)).thenReturn(new ReviewGrants.Authorized(approval, List.of("evidence-1")));
        for (var mode : List.of(ReviewProperties.Mode.SOURCE, ReviewProperties.Mode.EVIDENCE)) {
            when(approval.mode()).thenReturn(mode);
            responses.put(mode.name(), app.authorize(request));
            verify(grants).requireAdmission(mode, approval.plan());
        }
        when(grants.chatClosed("grant")).thenReturn(true);
        try {
            app.authorize(request);
            throw new AssertionError("Closed chat must not claim a new job");
        } catch (ResponseStatusException denied) {
            if (denied.getStatusCode().value() != 403) throw denied;
        }
        verify(db, times(2)).update(contains("engage:claimed"), eq("grant"));
        Files.writeString(dir.resolve("grants.json"), ReviewJson.json(responses));
    }
}
