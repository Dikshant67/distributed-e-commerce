package com.ecommerce.order.client;

import com.ecommerce.order.exception.InsufficientStockException;
import com.ecommerce.order.exception.InventoryProductNotFoundException;
import com.ecommerce.order.exception.InventoryReservationException;
import com.ecommerce.order.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class InventoryRestClientTest {

    private MockRestServiceServer mockServer;
    private InventoryRestClient inventoryRestClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8081");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        inventoryRestClient = new InventoryRestClient(builder.build());
    }

    @Test
    void reserveInventory_postsReservationPayload() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.orderId").value("ORD-101"))
                .andExpect(jsonPath("$.skuCode").value("IPHONE-15"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andRespond(withSuccess("{\"orderId\":\"ORD-101\"}", MediaType.APPLICATION_JSON));

        inventoryRestClient.reserveInventory("ORD-101", "IPHONE-15", 2);

        mockServer.verify();
    }

    @Test
    void reserveInventory_throwsInsufficientStockOnConflict() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(() -> inventoryRestClient.reserveInventory("ORD-101", "IPHONE-15", 99))
                .isInstanceOf(InsufficientStockException.class);

        mockServer.verify();
    }

    @Test
    void reserveInventory_throwsProductNotFoundOn404() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> inventoryRestClient.reserveInventory("ORD-101", "UNKNOWN", 1))
                .isInstanceOf(InventoryProductNotFoundException.class);

        mockServer.verify();
    }

    @Test
    void commitInventory_postsToCommitEndpoint() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations/ORD-101/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        inventoryRestClient.commitInventory("ORD-101");

        mockServer.verify();
    }

    @Test
    void releaseInventory_postsToReleaseEndpoint() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations/ORD-101/release"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        inventoryRestClient.releaseInventory("ORD-101");

        mockServer.verify();
    }

    @Test
    void commitInventory_maps404And409() {
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations/MISSING/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> inventoryRestClient.commitInventory("MISSING"))
                .isInstanceOf(ResourceNotFoundException.class);

        mockServer.reset();
        mockServer.expect(requestTo("http://localhost:8081/api/inventory/reservations/ORD-101/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(() -> inventoryRestClient.commitInventory("ORD-101"))
                .isInstanceOf(InventoryReservationException.class);

        mockServer.verify();
    }
}
