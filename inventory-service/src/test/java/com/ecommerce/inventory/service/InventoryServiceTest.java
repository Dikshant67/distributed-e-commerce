package com.ecommerce.inventory.service;

import com.ecommerce.inventory.Mapper.InventoryMapper;
import com.ecommerce.inventory.dto.InventoryRequest;
import com.ecommerce.inventory.dto.InventoryReservationRequest;
import com.ecommerce.inventory.dto.InventoryResponse;
import com.ecommerce.inventory.entity.Inventory;
import com.ecommerce.inventory.entity.InventoryReservation;
import com.ecommerce.inventory.entity.ReservationStatus;
import com.ecommerce.inventory.exception.InventoryAlreadyExistsException;
import com.ecommerce.inventory.exception.InventoryNotFoundException;
import com.ecommerce.inventory.repository.InventoryRepository;
import com.ecommerce.inventory.repository.InventoryReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private InventoryRepository inventoryRepo;

    @Mock
    private InventoryReservationRepository reservationRepo;

    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        inventoryService = new InventoryService(inventoryRepo, reservationRepo, new InventoryMapper());
    }

    @Test
    void checkInventory_returnsStockDetails() {
        Inventory inventory = new Inventory(1L, "IPHONE-15", 10);
        when(inventoryRepo.findBySkuCode("IPHONE-15")).thenReturn(Optional.of(inventory));

        InventoryResponse response = inventoryService.checkInventory("IPHONE-15");

        assertThat(response.getSkuCode()).isEqualTo("IPHONE-15");
        assertThat(response.isInStock()).isTrue();
        assertThat(response.getAvailableQuantity()).isEqualTo(10);
    }

    @Test
    void addInventory_throwsConflictWhenSkuExists() {
        when(inventoryRepo.existsBySkuCode("IPHONE-15")).thenReturn(true);

        assertThatThrownBy(() -> inventoryService.addInventory(new InventoryRequest("IPHONE-15", 10)))
                .isInstanceOf(InventoryAlreadyExistsException.class);
    }

    @Test
    void reserveInventory_deductsStockAndCreatesReservedRecord() {
        Inventory inventory = new Inventory(1L, "IPHONE-15", 10);
        InventoryReservationRequest request = new InventoryReservationRequest("ORD-101", "IPHONE-15", 2);

        when(reservationRepo.findByOrderId("ORD-101")).thenReturn(Optional.empty());
        when(inventoryRepo.findBySkuCodeForUpdate("IPHONE-15")).thenReturn(Optional.of(inventory));

        inventoryService.reserveInventory(request);

        assertThat(inventory.getQuantity()).isEqualTo(8);
        verify(inventoryRepo).save(inventory);

        ArgumentCaptor<InventoryReservation> captor = ArgumentCaptor.forClass(InventoryReservation.class);
        verify(reservationRepo).save(captor.capture());
        InventoryReservation saved = captor.getValue();
        assertThat(saved.getOrderId()).isEqualTo("ORD-101");
        assertThat(saved.getSkuCode()).isEqualTo("IPHONE-15");
        assertThat(saved.getQuantity()).isEqualTo(2);
        assertThat(saved.getStatus()).isEqualTo(ReservationStatus.RESERVED);
    }

    @Test
    void reserveInventory_isIdempotentWhenAlreadyReservedWithSameDetails() {
        InventoryReservation existing = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RESERVED, null, null);
        when(reservationRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(existing));

        inventoryService.reserveInventory(new InventoryReservationRequest("ORD-101", "IPHONE-15", 2));

        verify(inventoryRepo, never()).findBySkuCodeForUpdate(any());
        verify(inventoryRepo, never()).save(any());
        verify(reservationRepo, never()).save(any());
    }

    @Test
    void reserveInventory_throwsConflictWhenOrderExistsWithDifferentDetails() {
        InventoryReservation existing = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RESERVED, null, null);
        when(reservationRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() ->
                inventoryService.reserveInventory(new InventoryReservationRequest("ORD-101", "IPHONE-15", 5)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        verify(inventoryRepo, never()).save(any());
    }

    @Test
    void reserveInventory_throwsConflictWhenPreviouslyReleased() {
        InventoryReservation existing = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RELEASED, null, null);
        when(reservationRepo.findByOrderId("ORD-101")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() ->
                inventoryService.reserveInventory(new InventoryReservationRequest("ORD-101", "IPHONE-15", 2)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void reserveInventory_throwsConflictWhenInsufficientStock() {
        Inventory inventory = new Inventory(1L, "IPHONE-15", 10);
        when(reservationRepo.findByOrderId("ORD-102")).thenReturn(Optional.empty());
        when(inventoryRepo.findBySkuCodeForUpdate("IPHONE-15")).thenReturn(Optional.of(inventory));

        assertThatThrownBy(() ->
                inventoryService.reserveInventory(new InventoryReservationRequest("ORD-102", "IPHONE-15", 20)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(inventory.getQuantity()).isEqualTo(10);
        verify(reservationRepo, never()).save(any());
    }

    @Test
    void reserveInventory_throwsNotFoundWhenSkuMissing() {
        when(reservationRepo.findByOrderId("ORD-103")).thenReturn(Optional.empty());
        when(inventoryRepo.findBySkuCodeForUpdate("UNKNOWN")).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                inventoryService.reserveInventory(new InventoryReservationRequest("ORD-103", "UNKNOWN", 1)))
                .isInstanceOf(InventoryNotFoundException.class);
    }

    @Test
    void commitInventory_marksReservedAsCommittedWithoutChangingStock() {
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RESERVED, null, null);
        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));

        inventoryService.commitInventory("ORD-101");

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.COMMITTED);
        verify(reservationRepo).save(reservation);
        verifyNoInteractions(inventoryRepo);
    }

    @Test
    void commitInventory_isIdempotentWhenAlreadyCommitted() {
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.COMMITTED, null, null);
        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));

        inventoryService.commitInventory("ORD-101");

        verify(reservationRepo, never()).save(any());
    }

    @Test
    void commitInventory_throwsConflictWhenReleased() {
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RELEASED, null, null);
        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));

        assertThatThrownBy(() -> inventoryService.commitInventory("ORD-101"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void releaseInventory_restoresStockAndMarksReleased() {
        Inventory inventory = new Inventory(1L, "IPHONE-15", 8);
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RESERVED, null, null);

        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));
        when(inventoryRepo.findBySkuCodeForUpdate("IPHONE-15")).thenReturn(Optional.of(inventory));

        inventoryService.releaseInventory("ORD-101");

        assertThat(inventory.getQuantity()).isEqualTo(10);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        verify(inventoryRepo).save(inventory);
        verify(reservationRepo).save(reservation);
    }

    @Test
    void releaseInventory_isIdempotentWhenAlreadyReleased() {
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.RELEASED, null, null);
        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));

        inventoryService.releaseInventory("ORD-101");

        verify(inventoryRepo, never()).findBySkuCodeForUpdate(any());
        verify(inventoryRepo, never()).save(any());
        verify(reservationRepo, never()).save(any());
    }

    @Test
    void releaseInventory_throwsConflictWhenAlreadyCommitted() {
        InventoryReservation reservation = new InventoryReservation(
                1L, "ORD-101", "IPHONE-15", 2, ReservationStatus.COMMITTED, null, null);
        when(reservationRepo.findByOrderIdForUpdate("ORD-101")).thenReturn(Optional.of(reservation));

        assertThatThrownBy(() -> inventoryService.releaseInventory("ORD-101"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(inventoryRepo);
    }

    @Test
    void commitAndRelease_throwNotFoundWhenReservationMissing() {
        when(reservationRepo.findByOrderIdForUpdate("MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inventoryService.commitInventory("MISSING"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> inventoryService.releaseInventory("MISSING"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
    }
}
