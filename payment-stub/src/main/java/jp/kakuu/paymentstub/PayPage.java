package jp.kakuu.paymentstub;

import java.net.URI;
import java.time.Duration;
import jp.kakuu.paymentstub.StubModel.Delivery;
import jp.kakuu.paymentstub.StubModel.Outcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

/** pay_url の画面（カード入力の代わり）。カード番号は受け取らず、成功か失敗かを選ぶだけ。 */
@RestController
public class PayPage {

    private final PaymentStore store;

    public PayPage(PaymentStore store) {
        this.store = store;
    }

    @GetMapping(value = "/pay/{paymentId}", produces = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8")
    public String page(@PathVariable String paymentId) {
        long amount = store.amountOf(paymentId);
        String id = HtmlUtils.htmlEscape(paymentId);
        return """
                <!doctype html><html lang="ja"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1"><title>試験用 決済画面</title></head>
                <body><h1>試験用 決済画面</h1><p>支払番号 <code>%s</code></p><p id="amount">金額 %d 円</p>
                <form method="post" action="/pay/%s">
                  <label>通知の届け方 <select name="delivery">
                    <option value="normal">通常</option><option value="duplicate">2回届く</option>
                    <option value="delayed">遅れて届く（60秒）</option></select></label>
                  <button name="outcome" value="succeeded">支払う（成功）</button>
                  <button name="outcome" value="failed">支払えない（失敗）</button>
                </form></body></html>
                """.formatted(id, amount, id);
    }

    @PostMapping("/pay/{paymentId}")
    public ResponseEntity<Void> submit(@PathVariable String paymentId, @RequestParam Outcome outcome,
            @RequestParam(defaultValue = "normal") Delivery delivery) {
        URI back = UriComponentsBuilder.fromUri(store.returnUrlOf(paymentId)).queryParam("payment_id", paymentId).build().toUri();
        store.complete(paymentId, outcome, delivery, delivery == Delivery.delayed ? Duration.ofSeconds(60) : Duration.ZERO);
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(back).build();
    }
}
