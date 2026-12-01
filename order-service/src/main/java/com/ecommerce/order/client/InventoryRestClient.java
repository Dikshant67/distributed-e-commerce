package com.ecommerce.order.client;

import com.ecommerce.order.dto.InventoryReservationRequest;
import com.ecommerce.order.dto.InventoryResponse;
import com.ecommerce.order.exception.InsufficientStockException;
import com.ecommerce.order.exception.InventoryProductNotFoundException;
import com.ecommerce.order.exception.InventoryReservationException;
import com.ecommerce.order.exception.InventoryServiceUnavailableException;
import com.ecommerce.order.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Component
public class InventoryRestClient {

    private final RestClient restClient;

    public InventoryRestClient(@Qualifier("inventoryRestClientBean") RestClient restClient) {
        this.restClient = restClient;
    }

    public InventoryResponse isInStock(String skuCode)
            throws InventoryServiceUnavailableException, InventoryProductNotFoundException {

        try {
            return restClient.get()
                    .uri("/api/inventory/{skuCode}", skuCode)
                    .retrieve()
                    .onStatus(
                            status -> status.value() == 404,
                            (request, response) -> {
                                throw new InventoryProductNotFoundException(
                                        "Invalid SKU code: " + skuCode
                                );
                            }
                    )
                    .body(InventoryResponse.class);

        } catch (InventoryProductNotFoundException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new InventoryServiceUnavailableException(
                    "Inventory service is unavailable",
                    e
            );
        }
    }

    public void reserveInventory(String orderId, String skuCode, Integer quantity) {
        InventoryReservationRequest payload =
                new InventoryReservationRequest(orderId, skuCode, quantity);

        try {
            restClient.post()
                    .uri("/api/inventory/reservations")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .onStatus(
                            status -> status.value() == 404,
                            (request, response) -> {
                                throw new InventoryProductNotFoundException(
                                        "Invalid SKU code: " + skuCode
                                );
                            }
                    )
                    .onStatus(
                            status -> status.value() == 409,
                            (request, response) -> {
                                throw new InsufficientStockException(
                                        "Insufficient stock or reservation conflict for SKU: " + skuCode
                                );
                            }
                    )
                    .toBodilessEntity();

        } catch (InventoryProductNotFoundException | InsufficientStockException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new InventoryServiceUnavailableException(
                    "Inventory service is unavailable",
                    e
            );
        }
    }

    public void commitInventory(String orderId) {
        executeReservationAction("/api/inventory/reservations/{orderId}/commit", orderId);
    }

    public void releaseInventory(String orderId) {
        executeReservationAction("/api/inventory/reservations/{orderId}/release", orderId);
    }

    private void executeReservationAction(String uriTemplate, String orderId) {
        try {
            restClient.post()
                    .uri(uriTemplate, orderId)
                    .retrieve()
                    .onStatus(
                            status -> status.value() == 404,
                            (request, response) -> {
                                throw new ResourceNotFoundException(
                                        "Inventory reservation not found for order: " + orderId
                                );
                            }
                    )
                    .onStatus(
                            status -> status.value() == 409,
                            (request, response) -> {
                                throw new InventoryReservationException(
                                        "Invalid inventory reservation state transition for order: " + orderId
                                );
                            }
                    )
                    .toBodilessEntity();

        } catch (ResourceNotFoundException | InventoryReservationException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new InventoryServiceUnavailableException(
                    "Inventory service is unavailable",
                    e
            );
        }
    }
}
