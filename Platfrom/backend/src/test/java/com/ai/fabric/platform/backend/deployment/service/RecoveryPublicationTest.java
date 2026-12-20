package com.ai.fabric.platform.backend.deployment.service;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class RecoveryPublicationTest {
    private final ProductionRecoveryReview.DocumentImage image = new ProductionRecoveryReview.DocumentImage(
        "old","image","sha256:"+"a".repeat(64),"b".repeat(64),"binding","rel-12345678","c".repeat(64));

    @Test void acceptsOnlyASingleApplicationAndReleaseScopedVolume() {
        var right = new CoolifyApplicationStorageSummary("id","persistent","app-approved-rel-12345678",
            RecoveryPublication.MOUNT,null,false,null);
        RecoveryPublication.awaitMount("app",image.replacement(),()->List.of(right));
        assertThatThrownBy(()->RecoveryPublication.awaitMount("app","rel-87654321",()->List.of(right)))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->RecoveryPublication.awaitMount("other",image.replacement(),()->List.of(right)))
            .isInstanceOf(IllegalStateException.class);
        for (var bad : List.of(List.of(right,right),
                List.of(new CoolifyApplicationStorageSummary("id","persistent",right.name(),right.mountPath(),"/tmp",false,null)),
                List.of(new CoolifyApplicationStorageSummary("id","file",right.name(),right.mountPath(),null,false,null)))) {
            assertThatThrownBy(()->RecoveryPublication.awaitMount("app",image.replacement(),()->bad))
                .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void exactReaderAndNewIndexRequiredWithoutExportingOldStoreAccess() {
        var env = new HashMap<String,CoolifyEnvVar>();
        Map.of("LOOMAI_DOCUMENTS_BINDING_REF","binding",
            "LOOMAI_RUNTIME_RELEASE_ID",image.replacement(),
            "LOOMAI_DOCUMENTS_CONNECTOR_TYPE","S3_COMPATIBLE_OBJECT_STORAGE",
            "LOOMAI_DOCUMENTS_S3_OBJECT_VERSIONING_AVAILABLE","true",
            "LOOMAI_DOCUMENTS_S3_PATH_STYLE_ACCESS","false",
            "LOOMAI_DOCUMENTS_S3_ALLOW_PRIVATE_ENDPOINT","false",
            "LOOMAI_DOCUMENTS_S3_ALLOW_INSECURE_ENDPOINT","false",
            "AI_PROVIDERS_WEAVIATE_NATIVE_MULTI_TENANCY_ENABLED","true",
            "AI_PROVIDERS_WEAVIATE_ENABLED","true").forEach((k,v)->env.put(k,new CoolifyEnvVar(k,v,false,true,false,false)));
        var overrides = RecoveryPublication.environment(image,env,true);
        assertThat(overrides).hasSize(3).containsValue(image.manifest())
            .containsEntry("SPRING_CONFIG_ADDITIONAL_LOCATION","file:/run/loomai-review/index.properties");
        assertThat(RecoveryPublication.environment(image,Map.of(),false)).isEmpty();
        for (String key : List.copyOf(env.keySet())) {
            var previous=env.remove(key);
            assertThatThrownBy(()->RecoveryPublication.environment(image,env,true)).isInstanceOf(IllegalStateException.class);
            env.put(key,previous);
        }
        for (String key : List.of("AI_PROVIDERS_WEAVIATE_API_KEY","AI_PROVIDERS_WEAVIATE_HOST",
                "LOOMAI_DOCUMENTS_S3_ENDPOINT","LOOMAI_DOCUMENTS_S3_ALLOWED_ENDPOINT_HOST")) {
            assertThat(RecoveryPublication.replaced(key)).isTrue();
            env.put(key,new CoolifyEnvVar(key,"stale",false,true,false,false));
            assertThatThrownBy(()->RecoveryPublication.environment(image,env,true)).isInstanceOf(IllegalStateException.class);
            env.remove(key);
        }
        assertThat(RecoveryPublication.replaced("LOOMAI_DOCUMENTS_S3_ACCESS_KEY")).isFalse();
    }
}
