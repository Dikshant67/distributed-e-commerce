package com.ecommerce.payment.service;

import com.ecommerce.payment.DTO.GatewayOrderResponse;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Refund;
import lombok.RequiredArgsConstructor;
import org.json.JSONObject;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class RazorpayPaymentGateway implements PaymentGateway {

	private final RazorpayClient razorpayClient;

	@Override
	public GatewayOrderResponse createOrder(String orderId, BigDecimal amount) {
		try {
			JSONObject options = new JSONObject();
			options.put("amount", amount.multiply(BigDecimal.valueOf(100)).longValueExact());
			options.put("currency", "INR");
			options.put("receipt", orderId);
			Order order = razorpayClient.orders.create(options);
			return new GatewayOrderResponse(
					order.get("id"),
					order.get("currency"),
					amount,
					order.get("status"),
					"RAZORPAY"
			);
		} catch (RazorpayException e) {
			throw new IllegalStateException("Razorpay order creation failed", e);
		}
	}

	@Override
	public String refundPayment(String gatewayPaymentId, BigDecimal amount) {
		if (gatewayPaymentId == null || gatewayPaymentId.isBlank()) {
			throw new IllegalStateException("Gateway payment ID is required for refund");
		}
		try {
			JSONObject refundRequest = new JSONObject();
			refundRequest.put("amount", amount.multiply(BigDecimal.valueOf(100)).longValueExact());
			Refund refund = razorpayClient.payments.refund(gatewayPaymentId, refundRequest);
			return refund.get("id");
		} catch (RazorpayException e) {
			throw new IllegalStateException("Razorpay refund failed for payment: " + gatewayPaymentId, e);
		}
	}
}
