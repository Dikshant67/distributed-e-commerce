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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Slf4j
@RequiredArgsConstructor
public class InventoryService {

	private final InventoryRepository inventoryRepo;

	private final InventoryReservationRepository reservationRepo;

	private final InventoryMapper inventoryMapper;


	// Existing functionality

	public InventoryResponse checkInventory(String skuCode) {

		Inventory inventory = inventoryRepo.findBySkuCode(skuCode)
				.orElseThrow(
						() -> new InventoryNotFoundException(skuCode)
				);

		return inventoryMapper.toResponse(inventory);
	}


	public void addInventory(InventoryRequest request) {

		String skuCode = request.getSkuCode();

		if (inventoryRepo.existsBySkuCode(skuCode)) {
			throw new InventoryAlreadyExistsException(skuCode);
		}

		Inventory inventory = inventoryMapper.toEntity(request);

		try {
			inventoryRepo.save(inventory);

			log.info(
					"Inventory added successfully for SKU: {}",
					skuCode
			);

		} catch (DataIntegrityViolationException ex) {

			log.warn(
					"Inventory constraint violation for SKU: {}",
					skuCode
			);

			throw new InventoryAlreadyExistsException(skuCode);
		}
	}


	// 1. RESERVE INVENTORY

	@Transactional
	public void reserveInventory(
			InventoryReservationRequest request
	) {

		String orderId = request.getOrderId();

		String skuCode = request.getSkuCode();

		Integer requestedQuantity = request.getQuantity();


		// First check whether this order already has a reservation.

		InventoryReservation existingReservation =
				reservationRepo.findByOrderId(orderId).orElse(null);


		if (existingReservation != null) {

			validateSameReservation(
					existingReservation,
					skuCode,
					requestedQuantity
			);

			if (
					existingReservation.getStatus() == ReservationStatus.RESERVED ||
							existingReservation.getStatus() == ReservationStatus.COMMITTED
			) {

				log.info(
						"Reservation already exists for order: {}",
						orderId
				);

				return;
			}

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Previously released reservation cannot be reserved again"
			);
		}


		// Lock inventory row to prevent concurrent overselling.

		Inventory inventory = inventoryRepo
				.findBySkuCodeForUpdate(skuCode)
				.orElseThrow(
						() -> new InventoryNotFoundException(skuCode)
				);


		// Recheck after obtaining the inventory lock.
		// This handles concurrent duplicate requests for the same SKU.

		existingReservation =
				reservationRepo.findByOrderId(orderId).orElse(null);

		if (existingReservation != null) {

			validateSameReservation(
					existingReservation,
					skuCode,
					requestedQuantity
			);

			if (
					existingReservation.getStatus() == ReservationStatus.RESERVED ||
							existingReservation.getStatus() == ReservationStatus.COMMITTED
			) {
				return;
			}

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Reservation has already been released"
			);
		}


		Integer availableQuantity = inventory.getQuantity();


		if (availableQuantity < requestedQuantity) {

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Insufficient stock for SKU: " + skuCode
			);
		}


		// Deduct available stock.

		inventory.setQuantity(
				availableQuantity - requestedQuantity
		);

		inventoryRepo.save(inventory);


		// Create reservation record.

		InventoryReservation reservation =
				new InventoryReservation();

		reservation.setOrderId(orderId);

		reservation.setSkuCode(skuCode);

		reservation.setQuantity(requestedQuantity);

		reservation.setStatus(ReservationStatus.RESERVED);


		reservationRepo.save(reservation);


		log.info(
				"Inventory reserved successfully. OrderId={}, SKU={}, Quantity={}",
				orderId,
				skuCode,
				requestedQuantity
		);
	}


	// 2. COMMIT INVENTORY

	@Transactional
	public void commitInventory(String orderId) {

		InventoryReservation reservation =
				reservationRepo.findByOrderIdForUpdate(orderId)
						.orElseThrow(
								() -> new ResponseStatusException(
										HttpStatus.NOT_FOUND,
										"Reservation not found for order: " + orderId
								)
						);


		if (reservation.getStatus() == ReservationStatus.COMMITTED) {

			log.info(
					"Reservation already committed for order: {}",
					orderId
			);

			return;
		}


		if (reservation.getStatus() != ReservationStatus.RESERVED) {

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Cannot commit reservation with status: "
							+ reservation.getStatus()
			);
		}


		reservation.setStatus(ReservationStatus.COMMITTED);

		reservationRepo.save(reservation);


		log.info(
				"Inventory committed successfully for order: {}",
				orderId
		);
	}


	// 3. RELEASE INVENTORY

	@Transactional
	public void releaseInventory(String orderId) {

		InventoryReservation reservation =
				reservationRepo.findByOrderIdForUpdate(orderId)
						.orElseThrow(
								() -> new ResponseStatusException(
										HttpStatus.NOT_FOUND,
										"Reservation not found for order: " + orderId
								)
						);


		if (reservation.getStatus() == ReservationStatus.RELEASED) {

			log.info(
					"Reservation already released for order: {}",
					orderId
			);

			return;
		}


		if (reservation.getStatus() != ReservationStatus.RESERVED) {

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Cannot release reservation with status: "
							+ reservation.getStatus()
			);
		}


		// Lock inventory row before restoring stock.

		Inventory inventory = inventoryRepo
				.findBySkuCodeForUpdate(reservation.getSkuCode())
				.orElseThrow(
						() -> new InventoryNotFoundException(
								reservation.getSkuCode()
						)
				);


		// Restore reserved quantity.

		inventory.setQuantity(
				inventory.getQuantity() + reservation.getQuantity()
		);

		inventoryRepo.save(inventory);


		// Update reservation status.

		reservation.setStatus(ReservationStatus.RELEASED);

		reservationRepo.save(reservation);


		log.info(
				"Inventory released successfully. OrderId={}, SKU={}, Quantity={}",
				orderId,
				reservation.getSkuCode(),
				reservation.getQuantity()
		);
	}


	// Helper method

	private void validateSameReservation(
			InventoryReservation reservation,
			String skuCode,
			Integer quantity
	) {

		if (
				!reservation.getSkuCode().equals(skuCode) ||
						!reservation.getQuantity().equals(quantity)
		) {

			throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Order ID already exists with different reservation details"
			);
		}
	}
}