package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService.CustomerActor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static com.ai.fabric.platform.backend.externalintegration.PreparedBindingController.Selection;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PreparedBindingControllerTest {
    final ExternalIntegrationService service = mock(ExternalIntegrationService.class);
    final CustomerOfferEntitlementService accounts = mock(CustomerOfferEntitlementService.class);
    final ReviewedProductionTransfer review = mock(ReviewedProductionTransfer.class);
    final ObjectMapper mapper = new ObjectMapper();
    static final String COMMAND = """
        {"versionId":"version","targetProfileId":"target","selectedProfileId":"profile",
        "bindingSlotId":"slot1","approvalId":"approval1","operationKey":"op1",
        "expectedEntitlementRevision":2,"credentials":{"key":"canary"}}
        """;
    final String data = """
        {"customer":"customer","owner":"owner","offer":"offer","brain":"brain","issued":10,"until":600,
        "requests":[%s,%s]}
        """.formatted(COMMAND, COMMAND.replace("1","2"));

    PreparedBindingController controller(Path file) throws Exception {
        String pin = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        return spy(new PreparedBindingController(service, accounts, review, mapper, pin));
    }

    @Test void rejectsStaleOrSubstitutedFile(@TempDir Path tmp) throws Exception {
        var file = Files.writeString(tmp.resolve("bundle"), data);
        var controller = controller(file);
        assertFalse(controller.read(file, 15).toString().contains("canary"));
        for (long time : new long[] {9,600,601}) {
            assertThrows(ResponseStatusException.class, () -> controller.read(file, time));
        }
        Files.writeString(file, data.replace("canary","replacement"));
        assertThrows(ResponseStatusException.class, () -> controller.read(file, 20));
        for (String bad : new String[] {data.replace("slot2","slot1"), data.replace("600","9999"),
                data.replace("approval2","approval1"), data + "{}", "canary"}) {
            Files.writeString(file, bad);
            var c = controller(file);
            var error = assertThrows(ResponseStatusException.class, () -> c.read(file, 20));
            assertFalse(error.toString().contains("canary"));
        }
        verifyNoInteractions(service);
    }

    @Test void onlyExactOwnerAndSelectionInvokeNormalBind(@TempDir Path tmp) throws Exception {
        var file = Files.writeString(tmp.resolve("bundle"), data);
        var controller = controller(file);
        var pair = controller.read(file,20);
        doReturn(pair).when(controller).read(any(),anyLong());
        var selection = new Selection("approval1","target","version","slot1");
        when(accounts.requireCustomerActor()).thenReturn(new CustomerActor("customer","other"),
                new CustomerActor("other","owner"), new CustomerActor("customer","owner"));
        for (int i=0;i<3;i++) assertThrows(ResponseStatusException.class,
                () -> controller.confirm("offer","brain",selection));
        when(review.applies("brain","target")).thenReturn(true);
        assertThrows(ResponseStatusException.class, () -> controller.confirm("offer","other",selection));
        assertThrows(ResponseStatusException.class, () -> controller.confirm("other","brain",selection));
        for (var wrong : new Selection[] {new Selection("approval1","target","version","slot2"),
                new Selection("approval1","other","version","slot1"), new Selection("approval1","target","old","slot1")})
            assertThrows(ResponseStatusException.class, () -> controller.confirm("offer","brain",wrong));
        verifyNoInteractions(service);
        controller.confirm("offer","brain",selection);
        verify(service).bind("offer","brain",pair.requests().getFirst());
    }
}
