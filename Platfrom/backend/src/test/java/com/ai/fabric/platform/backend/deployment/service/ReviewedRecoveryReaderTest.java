package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageUploadEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.sha256;
import static com.ai.fabric.platform.backend.deployment.service.ReviewedRecoveryReader.*;

class ReviewedRecoveryReaderTest {
    private static FilePin file(String id,String revision) {
        return new FilePin(id,revision,false,new ObjectMapper().createObjectNode().put("chunkTokens",256));
    }
    private static Review review(List<FilePin> files) {
        return new Review("brain","release","worker","binding","docs","1".repeat(64),"2".repeat(64),files);
    }
    @Test void pinnedFilesOnly() {
        var rows=new ArrayList<>(IntStream.range(0,14).mapToObj(i -> file("row"+i,sha256("data"+i))).toList());
        validate(review(rows));
        assertThatThrownBy(()->validate(review(rows.subList(1,14)))).isInstanceOf(ResponseStatusException.class);
        rows.set(4,rows.getFirst());
        assertThatThrownBy(()->validate(review(rows))).isInstanceOf(ResponseStatusException.class);
        rows.set(4,file("row4",rows.getFirst().revision()));
        assertThatThrownBy(()->validate(review(rows))).isInstanceOf(ResponseStatusException.class);
    }
    @Test void onlyTheIndependentlyApprovedKeyIsAccepted() {
        String id="A".repeat(20), secret="b".repeat(40);
        var input=new Credentials(id,secret);
        String expected=sha256(id+"\n"+secret);
        checkKey(input,expected);
        assertThat(input.toString()).doesNotContain(id,secret);
        assertThatThrownBy(()->checkKey(new Credentials("B".repeat(20),secret),expected)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->checkKey(new Credentials(id,"c".repeat(40)),expected)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->checkKey(null,expected)).isInstanceOf(ResponseStatusException.class);
    }
    @Test void validatesAllRevisionInputsAndPrefix() {
        var row=new DocumentStorageUploadEntity();
        row.setId("row"); row.setStatus("UPLOADED"); row.setObjectKey("base/file"); row.setSizeBytes(12);
        row.setProviderVersionId("version"); row.setEtag("etag"); row.setSha256(sha256("content"));
        var f=file("row",sha256(String.join(":",sha256("base/file"),sha256("version"),sha256("etag"),"12",sha256("content"))));
        checkRevision(row,f,"base/");
        assertThatThrownBy(()->checkRevision(row,f,"other/")).isInstanceOf(ResponseStatusException.class);
        for (Runnable change:List.<Runnable>of(()->row.setProviderVersionId("new"),()->row.setEtag("updated"),
            ()->row.setSha256(sha256("other")),()->row.setSizeBytes(13),()->row.setStatus("DELETED"),
            ()->row.setObjectKey("base/new"),()->row.setLastError("failed"))) {
            row.setProviderVersionId("version");row.setEtag("etag");row.setSha256(sha256("content"));
            row.setSizeBytes(12);row.setStatus("UPLOADED");row.setObjectKey("base/file");
            change.run();
            assertThatThrownBy(()->checkRevision(row,f,"base/")).isInstanceOf(ResponseStatusException.class);
        }
    }
}
