package jp.kakuu.bulkywaste.web;

import jakarta.servlet.http.HttpServletResponse;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.ui.Model;
import org.springframework.validation.BindException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 画面の入口で起きた例外を HTTP の状態に変える 1 か所。リクエストが原因のもの（形の誤り・見つからない・今は受けられない・
 * DB の制約に当たった）は 4xx にし、500 にしない。決済会社につながらないときは 503。
 */
@ControllerAdvice
public class ErrorHandling {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorHandling.class);

    @ExceptionHandler(RuleViolation.class)
    String rule(RuleViolation e, HttpServletResponse res, Model model) {
        return page(res, model, Messages.status(e), Messages.text(e.reason()));
    }

    @ExceptionHandler({NotFoundException.class, NoResourceFoundException.class})
    String notFound(Exception e, HttpServletResponse res, Model model) {
        return page(res, model, HttpStatus.NOT_FOUND, "ページが見つかりません。URL をもう一度確かめてください。");
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
        HttpMessageNotReadableException.class, BindException.class, NumberFormatException.class})
    String badRequest(Exception e, HttpServletResponse res, Model model) {
        return page(res, model, HttpStatus.BAD_REQUEST, "入力の形が正しくありません。");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    String method(Exception e, HttpServletResponse res, Model model) {
        return page(res, model, HttpStatus.METHOD_NOT_ALLOWED, "この操作はできません。");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    String conflict(DataIntegrityViolationException e, HttpServletResponse res, Model model) {
        LOG.info("DB の制約で受け付けなかった: {}", e.getMostSpecificCause().getMessage());
        return page(res, model, HttpStatus.CONFLICT, "ほかの操作と重なったため受け付けられませんでした。画面を開き直してください。");
    }

    @ExceptionHandler(PaymentGateway.UnavailableException.class)
    String provider(PaymentGateway.UnavailableException e, HttpServletResponse res, Model model) {
        LOG.warn("決済会社につながらない: {}", e.getMessage());
        return page(res, model, HttpStatus.SERVICE_UNAVAILABLE, "決済会社につながりません。しばらくしてからもう一度お試しください。");
    }

    static String page(HttpServletResponse res, Model model, HttpStatus status, String message) {
        res.setStatus(status.value());
        model.addAttribute("status", status.value());
        model.addAttribute("message", message);
        return "error";
    }
}
