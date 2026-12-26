import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretValueConverter;
import org.springframework.core.env.StandardEnvironment;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Base64;

// Only the isolated, explicitly marked loopback clone. Never write to a serving database.
class ProductionSecretCheck {
    static final String URL = "jdbc:postgresql://localhost:5432/platform?sslmode=verify-full&sslrootcert=/ca.pem&connectTimeout=5";

    static PlatformSecretValueConverter converter() {
        return new PlatformSecretValueConverter(new InstallationProperties(), new StandardEnvironment());
    }

    public static void main(String[] args) {
        try {
            var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
            String password = input.readLine();
            String key = input.readLine();
            if (args.length != 0 || password.isBlank() || Base64.getDecoder().decode(key).length != 32
                    || input.readLine() != null) throw new IllegalArgumentException();
            // Use the actual hosted environment property name, not a Java-only override.
            var env = new StandardEnvironment();
            env.getPropertySources().addFirst(new org.springframework.core.env.SystemEnvironmentPropertySource(
                    "isolated", java.util.Map.of("PLATFORM_INSTALLATION_SECRET_ENCRYPTION_KEY", key)));
            var writer = new PlatformSecretValueConverter(new InstallationProperties(), env);
            int count = 0;
            try (var db = DriverManager.getConnection(URL, "platform_service", password);
                 var sql = db.createStatement()) {
                db.setAutoCommit(false);
                try (var marker = sql.executeQuery("""
                        SELECT current_database()='platform' AND current_user='platform_service'
                          AND inet_server_addr()='127.0.0.1'::inet
                          AND current_setting('loomai.migration_clone',true)='ephemeral'
                          AND NOT EXISTS (SELECT FROM pg_namespace WHERE nspname='loomai_authoring_v1')
                          AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid())
                        """)) {
                    if (!marker.next() || !marker.getBoolean(1)) throw new IllegalStateException();
                }
                sql.execute("CREATE TEMP TABLE wrapped (name TEXT PRIMARY KEY, value TEXT NOT NULL) ON COMMIT DROP");
                try (var rows = sql.executeQuery("SELECT name, secret_value FROM public.platform_secrets");
                     var insert = db.prepareStatement("INSERT INTO pg_temp.wrapped VALUES (?, ?)")) {
                    while (rows.next()) {
                        String value = rows.getString(2);
                        if (value.startsWith("loomai-secret:")) throw new IllegalStateException();
                        insert.setString(1, rows.getString(1));
                        insert.setString(2, writer.convertToDatabaseColumn(value));
                        insert.addBatch();
                        count++;
                    }
                    insert.executeBatch();
                }
                var reader = new PlatformSecretValueConverter(new InstallationProperties(), env);
                var withoutKey = converter();
                int verified = 0;
                try (var rows = sql.executeQuery("""
                        SELECT s.secret_value, w.value FROM public.platform_secrets s
                        FULL JOIN pg_temp.wrapped w USING (name)
                        """)) {
                    while (rows.next()) {
                        var encoded = rows.getString(2);
                        if (!encoded.startsWith("loomai-secret:v1:") ||
                            !rows.getString(1).equals(reader.convertToEntityAttribute(encoded))) {
                            throw new IllegalStateException();
                        }
                        try {
                            withoutKey.convertToEntityAttribute(encoded);
                            throw new AssertionError();
                        } catch (IllegalStateException required) {
                            verified++;
                        }
                    }
                }
                if (count == 0 || count != verified) throw new IllegalStateException();
                if (sql.executeUpdate("""
                        UPDATE public.platform_secrets s SET secret_value=w.value
                        FROM pg_temp.wrapped w WHERE s.name=w.name
                        """) != count) throw new IllegalStateException();
                db.commit();
            }
            try (var db = DriverManager.getConnection(URL, "platform_service", password);
                 var sql = db.createStatement();
                 var rows = sql.executeQuery("SELECT secret_value FROM public.platform_secrets")) {
                var reader = new PlatformSecretValueConverter(new InstallationProperties(), env);
                int restored = 0;
                while (rows.next()) {
                    String value = rows.getString(1);
                    if (!value.startsWith("loomai-secret:v1:") || reader.convertToEntityAttribute(value) == null)
                        throw new IllegalStateException();
                    restored++;
                }
                if (count != restored) throw new IllegalStateException();
                System.out.println("Isolated encryption, reconnect and missing-key refusal: " + restored + " records");
            }
        } catch (Exception | AssertionError failed) {
            // Do not forward JDBC messages, keys or failed records.
            System.err.println("Credential compatibility check failed: " + failed.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
