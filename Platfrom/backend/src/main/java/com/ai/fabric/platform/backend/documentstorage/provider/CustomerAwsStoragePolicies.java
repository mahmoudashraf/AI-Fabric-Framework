package com.ai.fabric.platform.backend.documentstorage.provider;

import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageConnectionEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/** AWS-enforced ceilings: source reads and Console writes never share a session policy. */
public final class CustomerAwsStoragePolicies {
    private static final ObjectMapper JSON = new ObjectMapper();
    private CustomerAwsStoragePolicies() { }
    public static ObjectNode config(DocumentStorageConnectionEntity c) {
        try { return (ObjectNode) JSON.readTree(c.getAwsConfigJson()); }
        catch (Exception invalid) { throw new IllegalStateException("AWS storage configuration is incomplete."); }
    }
    public static ObjectNode read(DocumentStorageConnectionEntity c, String prefix, boolean metadata) {
        var policy=policy(); var statements=policy.withArray("Statement");
        String bucket="arn:aws:s3:::"+c.getBucket();
        statements.add(JSON.valueToTree(Map.of("Effect","Allow","Action",List.of("s3:ListBucket"),"Resource",bucket,
            "Condition",Map.of("StringLike",Map.of("s3:prefix",prefix+"*")))));
        statements.add(JSON.valueToTree(Map.of("Effect","Allow","Action",List.of("s3:GetObject","s3:GetObjectVersion"),"Resource",bucket+"/"+prefix+"*")));
        if(metadata) statements.add(JSON.valueToTree(Map.of("Effect","Allow","Action",List.of("s3:GetBucketLocation",
            "s3:GetBucketPublicAccessBlock","s3:GetEncryptionConfiguration","s3:GetBucketVersioning"),"Resource",bucket)));
        restrictS3(c,policy);kms(c,policy,false); return policy;
    }
    public static ObjectNode write(DocumentStorageConnectionEntity c, String key, boolean folder) {
        var policy=policy();
        policy.withArray("Statement").add(JSON.valueToTree(Map.of("Effect","Allow","Action",List.of("s3:PutObject","s3:GetObject"),
            "Resource","arn:aws:s3:::"+c.getBucket()+"/"+key+(folder?"*":""))));
        restrictS3(c,policy);kms(c,policy,true); return policy;
    }
    private static void restrictS3(DocumentStorageConnectionEntity c,ObjectNode policy){
        for(var value:policy.withArray("Statement")){
            var condition=((ObjectNode)value).withObject("/Condition");
            condition.withObject("/Bool").put("aws:SecureTransport","true");
            condition.withObject("/StringEquals").put("aws:ResourceAccount",config(c).path("accountId").asText());
        }
    }
    private static void kms(DocumentStorageConnectionEntity c,ObjectNode policy,boolean write) {
        String arn=config(c).path("kmsKeyArn").asText(""); if(arn.isBlank())return;
        policy.withArray("Statement").add(JSON.valueToTree(Map.of("Effect","Allow","Action",write
            ?List.of("kms:GenerateDataKey","kms:Decrypt"):List.of("kms:Decrypt"),"Resource",arn,
            "Condition",Map.of("StringEquals",Map.of("kms:ViaService","s3."+c.getRegion()+".amazonaws.com")))));
    }
    private static ObjectNode policy() { var value=JSON.createObjectNode();value.put("Version","2012-10-17");value.putArray("Statement");return value; }
    public static ObjectNode template(DocumentStorageConnectionEntity c,String principal) {
        var cfg=config(c);var template=JSON.createObjectNode();template.put("AWSTemplateFormatVersion","2010-09-09");
        template.put("Description","LoomAI limited document storage access. Creates IAM roles only. Does not change the bucket or its data.");
        var resources=template.putObject("Resources");var outputs=template.putObject("Outputs");
        role(c,resources,outputs,"DocumentReader",principal,read(c,c.getRootPrefix(),true));
        if(cfg.path("uploadsEnabled").asBoolean()) role(c,resources,outputs,"ConsoleUploader",principal,write(c,c.getRootPrefix(),true));
        return template;
    }
    private static void role(DocumentStorageConnectionEntity c,ObjectNode resources,ObjectNode outputs,String id,String principal,JsonNode policy) {
        var role=resources.putObject(id);role.put("Type","AWS::IAM::Role");var props=role.putObject("Properties");
        props.put("RoleName",roleName(c,id));props.put("MaxSessionDuration",3600);
        var trust=policy();trust.withArray("Statement").add(JSON.valueToTree(Map.of("Effect","Allow","Action","sts:AssumeRole",
            "Principal",Map.of("AWS",principal),"Condition",Map.of("StringEquals",Map.of("sts:ExternalId",config(c).path("externalId").asText())))));
        props.set("AssumeRolePolicyDocument",trust);
        props.putArray("Policies").addObject().put("PolicyName","LoomAIDocumentAccess").set("PolicyDocument",policy);
        outputs.putObject(id+"Arn").putObject("Value").putArray("Fn::GetAtt").add(id).add("Arn");
    }
    public static String roleName(DocumentStorageConnectionEntity c,String id) {
        return "LoomAI-"+id+"-"+c.getId().replace("dsc-", "").replace("-", "").substring(0,20);
    }
}
