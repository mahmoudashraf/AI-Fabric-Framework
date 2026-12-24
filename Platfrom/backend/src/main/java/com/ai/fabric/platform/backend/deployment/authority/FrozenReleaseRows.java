package com.ai.fabric.platform.backend.deployment.authority;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Fresh post-lock reads only. The caller validates the returned evidence and loads current secrets separately. */
record FrozenReleaseRows(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                         DeploymentReleaseEntity release, DeploymentVersionEntity version,
                         RuntimeAuthorityEntity authority, RuntimeAuthoritySnapshotEntity snapshot) {
    // PostgreSQL JDBC can pipeline these fixed parameterized reads without a separate round trip for each.
    private static final String READ = """
        select * from platform_deployments where id=?;
        select * from deployment_target_profiles where id=?;
        select * from platform_deployment_releases where id=?;
        select * from platform_deployment_versions where id=?;
        select * from platform_runtime_target_authorities where deployment_id=? and target_profile_id=?;
        select * from platform_runtime_authority_snapshots where id=?
        """;

    static FrozenReleaseRows readIfSupported(JdbcTemplate jdbc, DeploymentReleaseEntity release) {
        if (jdbc == null || jdbc.getDataSource() == null) return null;
        return jdbc.execute((ConnectionCallback<FrozenReleaseRows>) connection -> {
            if (!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return null;
            try (var query = connection.prepareStatement(READ)) {
                query.setString(1, release.getDeploymentId());
                query.setString(2, release.getTargetProfileId());
                query.setString(3, release.getId());
                query.setString(4, release.getDeploymentVersionId());
                query.setString(5, release.getDeploymentId());
                query.setString(6, release.getTargetProfileId());
                query.setString(7, release.getRuntimeAuthoritySnapshotId());
                if (!query.execute()) throw missing();
                var rows = new FrozenReleaseRows(one(query, DeploymentEntity.class), one(query, DeploymentTargetProfileEntity.class),
                    one(query, DeploymentReleaseEntity.class), one(query, DeploymentVersionEntity.class),
                    one(query, RuntimeAuthorityEntity.class), one(query, RuntimeAuthoritySnapshotEntity.class));
                if (query.getResultSet() != null || query.getUpdateCount() != -1) throw missing();
                return rows;
            }
        });
    }

    private static <T> T one(PreparedStatement query, Class<T> type) throws SQLException {
        T row;
        try (var results = query.getResultSet()) {
            if (results == null || !results.next()) throw missing();
            row = BeanPropertyRowMapper.newInstance(type).mapRow(results, 0);
            if (results.next()) throw missing();
        }
        query.getMoreResults();
        return row;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Exact frozen worker authority row is unavailable.");
    }
}
