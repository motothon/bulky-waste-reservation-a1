package jp.kakuu.paymentstub;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 別紙4 の 3 つの API。 */
@RestController
public class PaymentApi {

    public record CreatePaymentRequest(
            @NotBlank @Size(max = 64) String orderId,
            @NotNull @Positive Long amount,
            @NotBlank @Size(max = 2048) String returnUrl) {
    }

    public record CreatePaymentResponse(String paymentId, String payUrl) {
    }

    public record PaymentView(String status, long amount, long refundedAmount) {
    }

    public record RefundRequest(
            @NotBlank String paymentId,
            @NotNull @Positive Long amount,
            @NotBlank @Size(max = 64) String requestId) {
    }

    public record RefundResponse(String refundId, String status) {
    }

    private final PaymentStore store;

    public PaymentApi(PaymentStore store) {
        this.store = store;
    }

    @PostMapping("/payments")
    public CreatePaymentResponse create(@Valid @RequestBody CreatePaymentRequest request) {
        return store.create(request.orderId(), request.amount(), parseReturnUrl(request.returnUrl()));
    }

    /** 支払画面から戻す先。絶対の http(s) URL だけを受け付ける。 */
    private static java.net.URI parseReturnUrl(String value) {
        try {
            java.net.URI uri = new java.net.URI(value);
            if (uri.isAbsolute() && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null) {
                return uri;
            }
        } catch (java.net.URISyntaxException e) {
            // 下で 400 にする
        }
        throw new StubErrors.BadRequest("return_url must be an absolute http(s) URL");
    }

    @GetMapping("/payments/{paymentId}")
    public PaymentView get(@PathVariable String paymentId) {
        return store.view(paymentId);
    }

    @PostMapping("/refunds")
    public RefundResponse refund(@Valid @RequestBody RefundRequest request) throws InterruptedException {
        return store.refund(request.paymentId(), request.amount(), request.requestId());
    }

    @GetMapping("/")
    public ResponseEntity<Map<String, String>> index() {
        return ResponseEntity.ok(Map.of("service", "payment-stub"));
    }
}
