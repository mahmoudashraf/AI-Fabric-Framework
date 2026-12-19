package com.ai.fabric.platform.backend.documentstorage.provider;

import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageConnectionEntity;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class CustomerAwsStoragePoliciesTest {
    static DocumentStorageConnectionEntity connection(){
        var c=new DocumentStorageConnectionEntity();c.setId("dsc-12345678-1234-1234-1234-123456789012");c.setBucket("customer-documents");c.setRegion("eu-north-1");c.setRootPrefix("knowledge/");
        c.setAwsConfigJson("{\"accountId\":\"123456789012\",\"externalId\":\"loomai-external-id\",\"uploadsEnabled\":true}");return c;
    }
    @Test void runtimeReadSessionCannotUploadDeleteAdministerOrEscapeFolder(){
        var policy=CustomerAwsStoragePolicies.read(connection(),"knowledge/staging/",false);
        assertThat(policy.toString()).contains("s3:GetObject","s3:GetObjectVersion","s3:ListBucket","knowledge/staging/*","aws:ResourceAccount","aws:SecureTransport")
            .doesNotContain("s3:Put","s3:Delete","iam:","sts:","knowledge/production/");
        assertThat(policy.toString().length()).isLessThan(2048);
    }
    @Test void uploadSessionIsBoundToExactlyOneObjectAndHasNoDeletePermission(){
        var policy=CustomerAwsStoragePolicies.write(connection(),"knowledge/staging/du-123/policy.txt",false);
        assertThat(policy.toString()).contains("s3:PutObject","s3:GetObject","arn:aws:s3:::customer-documents/knowledge/staging/du-123/policy.txt")
            .doesNotContain("s3:Delete","s3:ListBucket","policy.txt*","s3:PutBucket");
    }
    @Test void templateCreatesOnlyTwoNarrowRolesAndRequiresConnectionSpecificExternalId(){
        var template=CustomerAwsStoragePolicies.template(connection(),"arn:aws:iam::111111111111:user/loomai");
        assertThat(template.path("Resources")).hasSize(2);
        for(var resource:template.path("Resources")){
            assertThat(resource.path("Type").asText()).isEqualTo("AWS::IAM::Role");
            assertThat(resource.at("/Properties/AssumeRolePolicyDocument/Statement/0/Condition/StringEquals/sts:ExternalId").asText()).isEqualTo("loomai-external-id");
        }
        assertThat(template.toString()).doesNotContain("AWS::S3::Bucket","s3:Delete","AdministratorAccess","secretAccessKey");
    }
    @Test void readonlyTemplateHasNoUploaderRole(){
        var c=connection();c.setAwsConfigJson(c.getAwsConfigJson().replace("true","false"));
        var template=CustomerAwsStoragePolicies.template(c,"arn:aws:iam::111111111111:user/loomai");
        assertThat(template.path("Resources")).hasSize(1);assertThat(template.toString()).doesNotContain("s3:PutObject","ConsoleUploader");
    }
}
