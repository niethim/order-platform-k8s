package com.orderplatform.inventory.api;

import com.orderplatform.inventory.config.FaultProperties;
import com.orderplatform.inventory.service.InventoryStockService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = InventoryController.class)
@Import({FaultInjectionFilter.class, CustomerIdentityFilter.class, GlobalExceptionHandler.class})
class InventoryControllerWebMvcTest {

    private static final String CUSTOMER_ID = UUID.randomUUID().toString();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private InventoryStockService stockService;

    @Test
    void putStockReturns200ForValidRequestAndBoundaries() throws Exception {
        Instant now = Instant.parse("2026-12-11T05:30:00.123456Z");
        when(stockService.upsertStock("ABC", 0)).thenReturn(new StockResponse("ABC", 0, now));
        String sku64 = "A".repeat(64);
        when(stockService.upsertStock(sku64, 1_000_000)).thenReturn(new StockResponse(sku64, 1_000_000, now));

        mockMvc.perform(put("/api/inventory/ABC")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": 0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("ABC"))
            .andExpect(jsonPath("$.availableQty").value(0))
            .andExpect(jsonPath("$.updatedAt").value("2026-12-11T05:30:00.123456Z"));

        mockMvc.perform(put("/api/inventory/" + sku64)
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": 1000000}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value(sku64))
            .andExpect(jsonPath("$.availableQty").value(1_000_000));
    }

    @Test
    void getStockReturns200WhenPresentAnd404ProblemDetailWhenMissing() throws Exception {
        Instant now = Instant.parse("2026-12-11T05:30:00.123456Z");
        when(stockService.getStock("SKU-100")).thenReturn(new StockResponse("SKU-100", 50, now));
        when(stockService.getStock("SKU-404")).thenThrow(new StockNotFoundException("SKU-404"));

        mockMvc.perform(get("/api/inventory/SKU-100")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sku").value("SKU-100"))
            .andExpect(jsonPath("$.availableQty").value(50));

        mockMvc.perform(get("/api/inventory/SKU-404")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:not-found"))
            .andExpect(jsonPath("$.title").value("Not Found"))
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.detail").isNotEmpty())
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-404"));
    }

    @Test
    void rejectsMissingCustomerIdWith401ProblemDetail() throws Exception {
        mockMvc.perform(get("/api/inventory/SKU-100"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:unauthorized"))
            .andExpect(jsonPath("$.title").value("Unauthorized"))
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.detail").isNotEmpty())
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-100"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1-2-3-4-5", "not-a-uuid", "550e8400e29b41d4a716446655440000"})
    void rejectsInvalidCustomerIdWith400ProblemDetail(String badHeader) throws Exception {
        mockMvc.perform(get("/api/inventory/SKU-100")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, badHeader))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:validation-error"))
            .andExpect(jsonPath("$.title").value("Bad Request"))
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.detail").isNotEmpty())
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-100"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AB", "sku-100", "SKU_100"})
    void rejectsInvalidSkuFormatWith400ProblemDetail(String badSku) throws Exception {
        mockMvc.perform(get("/api/inventory/" + badSku)
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:validation-error"))
            .andExpect(jsonPath("$.title").value("Bad Request"))
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.detail").isNotEmpty())
            .andExpect(jsonPath("$.instance").value("/api/inventory/" + badSku));
    }

    @Test
    void rejectsTooLongSkuAndOutOfBoundsAndMalformedBodyWith400ProblemDetail() throws Exception {
        String sku65 = "A".repeat(65);
        mockMvc.perform(put("/api/inventory/" + sku65)
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": 10}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(put("/api/inventory/SKU-100")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"availableQty\": -1}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:validation-error"))
            .andExpect(jsonPath("$.title").value("Bad Request"))
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.detail").isNotEmpty())
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-100"));

        mockMvc.perform(put("/api/inventory/SKU-100")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{bad-json"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void returns405And500ProblemDetailWithoutLeakingInternals() throws Exception {
        mockMvc.perform(post("/api/inventory/SKU-100")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:method-not-allowed"))
            .andExpect(jsonPath("$.status").value(405))
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-100"));

        when(stockService.getStock("SKU-ERR")).thenThrow(new RuntimeException("sensitive internal DB detail"));
        mockMvc.perform(get("/api/inventory/SKU-ERR")
                .header(CustomerIdentityFilter.CUSTOMER_ID_HEADER, CUSTOMER_ID))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:problem:internal-error"))
            .andExpect(jsonPath("$.title").value("Internal Server Error"))
            .andExpect(jsonPath("$.status").value(500))
            .andExpect(jsonPath("$.detail").value("An unexpected internal error occurred"))
            .andExpect(jsonPath("$.instance").value("/api/inventory/SKU-ERR"));
    }
}
