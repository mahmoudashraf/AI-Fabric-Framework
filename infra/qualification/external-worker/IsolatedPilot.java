import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

/** Run in a test-only class path. Never boot a server with an operator environment. */
public final class IsolatedPilot {
    public static void main(String[] args) {
        String[] tests = switch (args[0]) {
            case "vega" -> new String[]{
                "com.ai.fabric.runtime.workflow.ConversationTeamIntegrationTest",
                "com.ai.fabric.runtime.worker.WorkerJourneyTest",
                "com.ai.fabric.runtime.worker.WorkerEventsTest",
                "com.ai.fabric.runtime.mcp.RuntimeMcpActivityTest"
            };
            case "receiver" -> new String[]{
                "com.produs.review.ReviewIntegrationTest", "com.produs.review.ReviewTransportTest"
            };
            default -> throw new IllegalArgumentException("No such pilot");
        };
        var request = LauncherDiscoveryRequestBuilder.request();
        for (String test : tests) request.selectors(DiscoverySelectors.selectClass(test));
        var summary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request.build(), summary);
        var result = summary.getSummary();
        for (var failure : result.getFailures()) {
            Throwable error = failure.getException();
            while (error.getCause() != null && error.getCause() != error) error = error.getCause();
            System.err.println("FAILED " + failure.getTestIdentifier().getDisplayName()
                + " (" + error.getClass().getName() + ")");
        }
        if (result.getTotalFailureCount() > 0 || result.getTestsSucceededCount() != result.getTestsFoundCount()
            || result.getTestsSucceededCount() < tests.length) throw new IllegalStateException("Pilot incomplete");
        System.out.println("PASS " + args[0] + " " + result.getTestsSucceededCount() + " tests, zero skipped");
    }
}
