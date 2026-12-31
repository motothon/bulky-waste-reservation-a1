package jp.kakuu.bulkywaste.infrastructure.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** 決済会社の API（別紙4、JSON は snake_case）。返事が無いときは読み取りタイムアウトで打ち切る。 */
@Component
public class HttpPaymentGateway implements PaymentGateway {

    record CreateRequest(@JsonProperty("order_id") String orderId, long amount, @JsonProperty("return_url") String returnUrl) {
    }

    record CreateResponse(@JsonProperty("payment_id") String paymentId, @JsonProperty("pay_url") String payUrl) {
    }

    record PaymentResponse(String status, Long amount, @JsonProperty("refunded_amount") Long refundedAmount) {
    }

    record RefundRequest(@JsonProperty("payment_id") String paymentId, long amount, @JsonProperty("request_id") String requestId) {
    }

    record RefundResponse(@JsonProperty("refund_id") String refundId, String status) {
    }

    private final RestClient http;

    public HttpPaymentGateway(@Value("${app.payment.api-base-url}") String baseUrl,
            @Value("${app.payment.connect-timeout:3s}") Duration connectTimeout,
            @Value("${app.payment.read-timeout:5s}") Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        factory.setReadTimeout(readTimeout);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public CreatedPayment create(String orderId, int amountYen, String returnUrl) {
        try {
            CreateResponse res = http.post().uri("/payments").contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateRequest(orderId, amountYen, returnUrl)).retrieve().body(CreateResponse.class);
            if (res == null || res.paymentId() == null || res.payUrl() == null) {
                throw new UnavailableException("POST /payments returned no payment_id", null);
            }
            return new CreatedPayment(res.paymentId(), res.payUrl());
        } catch (RestClientException e) {
            throw new UnavailableException("POST /payments failed: " + e.getMessage(), e);
        }
    }

    @Override
    public ProviderPayment get(String providerPaymentId) {
        try {
            PaymentResponse res = http.get().uri("/payments/{id}", providerPaymentId).retrieve().body(PaymentResponse.class);
            if (res == null || res.status() == null || res.amount() == null) {
                throw new UnavailableException("GET /payments returned no status", null);
            }
            return new ProviderPayment(res.status(), res.amount(), res.refundedAmount() == null ? 0 : res.refundedAmount());
        } catch (RestClientException e) {
            throw new UnavailableException("GET /payments failed: " + e.getMessage(), e);
        }
    }

    @Override
    public RefundResult refund(String providerPaymentId, int amountYen, UUID requestId) {
        try {
            RefundResponse res = http.post().uri("/refunds").contentType(MediaType.APPLICATION_JSON)
                    .body(new RefundRequest(providerPaymentId, amountYen, requestId.toString())).retrieve().body(RefundResponse.class);
            if (res == null || res.refundId() == null || !"succeeded".equals(res.status())) {
                return new RefundResult.Unknown("unexpected refund response: " + res);
            }
            return new RefundResult.Succeeded(res.refundId());
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is4xxClientError()) {
                return new RefundResult.Rejected(e.getStatusCode().value(), e.getResponseBodyAsString());
            }
            return new RefundResult.Unknown("HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            return new RefundResult.Unknown(e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (RestClientException e) {
            return new RefundResult.Unknown(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
