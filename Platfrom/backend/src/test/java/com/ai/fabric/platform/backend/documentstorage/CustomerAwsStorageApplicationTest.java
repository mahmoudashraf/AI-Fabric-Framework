package com.ai.fabric.platform.backend.documentstorage;

import com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsDocumentStorageProvider;
import com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageConnectionRepository;
import com.ai.fabric.platform.backend.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:customer-aws-storage-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
    "platform.document-storage.hosted.enabled=false","platform.bootstrap.sample-enabled=false","platform.auth.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerAwsStorageApplicationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired DocumentStorageConnectionRepository connections;
    @MockBean CustomerAwsDocumentStorageProvider aws;

    @Test void verifiedRoleGrantSurvivesRealRepositoryVersionUpdatesAndDisconnectReplay() throws Exception {
        jdbc.update("INSERT INTO platform_customers(id,name,slug,status,created_at,updated_at) VALUES ('aws-owner','AWS owner','aws-owner','ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO platform_customer_tenants(id,customer_id,name,slug,status,created_at,updated_at) VALUES ('aws-tenant','aws-owner','Tenant','aws-tenant','ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO platform_deployments(id,customer_id,tenant_id,name,environment_name,template_id,status,created_at,updated_at) VALUES ('aws-dep','aws-owner','aws-tenant','AWS test','staging','custom-start-from-scratch','DRAFT',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        when(aws.enabled()).thenReturn(true);
        when(aws.verify(any(),any(),any(),anyBoolean(),any())).thenAnswer(call->{
            var connection=(com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageConnectionEntity)call.getArgument(0);
            var cfg=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(connection.getAwsConfigJson());
            return cfg.put("readerRoleArn",(String)call.getArgument(1)).put("uploadRoleArn",(String)call.getArgument(2)).put("verifiedAt",java.time.Instant.now().toString());
        });
        String base="/api/deployments/aws-dep/document-storage/connections";
        var admin=authentication(new UsernamePasswordAuthenticationToken(new PlatformPrincipal("test-admin",PlatformRole.PLATFORM_ADMIN,"Admin","TEST"),null,
            List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"))));
        String created=mvc.perform(post(base+"/aws").with(admin).contentType("application/json").content("""
            {"name":"Customer AWS","accountId":"123456789012","bucket":"test-existing-bucket","region":"eu-north-1","rootPrefix":"knowledge/","uploadsEnabled":true,"operationKey":"aws-create"}
            """)).andExpect(status().isOk()).andExpect(jsonPath("status").value("AWAITING_AUTHORIZATION")).andReturn().getResponse().getContentAsString();
        String id=mapper.readTree(created).path("id").asText();
        String authorize="""
            {"readerRoleArn":"arn:aws:iam::123456789012:role/reader","uploadRoleArn":"arn:aws:iam::123456789012:role/uploader","confirmTestWrite":true,"operationKey":"aws-check"}
            """;
        mvc.perform(post(base+"/"+id+"/aws/authorize").with(admin).contentType("application/json").content(authorize))
            .andExpect(status().isOk()).andExpect(jsonPath("status").value("READY"));
        assertThat(connections.findById(id).orElseThrow().getStatus()).isEqualTo("READY");
        assertThat(connections.findById(id).orElseThrow().getRevision()).isGreaterThanOrEqualTo(2);
        mvc.perform(post(base+"/"+id+"/aws/authorize").with(admin).contentType("application/json").content(authorize)).andExpect(status().isOk());
        verify(aws,times(1)).verify(any(),any(),any(),anyBoolean(),any());
        for(int i=0;i<2;i++)mvc.perform(post(base+"/"+id+"/aws/disconnect").with(admin).contentType("application/json").content("{\"operationKey\":\"disconnect\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("status").value("DISCONNECTED"));
        assertThat(connections.findById(id).orElseThrow().getRevision()).isEqualTo(3);
        mvc.perform(post("/api/document-storage/runtime/readers/aws-dep/stage").with(admin)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/document-storage/runtime/readers/aws-dep/stage")).andExpect(status().isUnauthorized());
        mvc.perform(get(base)).andExpect(status().isUnauthorized());
    }
}
