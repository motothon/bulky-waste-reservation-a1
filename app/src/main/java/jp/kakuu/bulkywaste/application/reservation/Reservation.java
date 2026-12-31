package jp.kakuu.bulkywaste.application.reservation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;

/** 申込 1 件（DB の reservation と明細）。 */
public record Reservation(
        long id,
        String receptionNo,
        String channel,
        ReservationStatus status,
        int townId,
        int districtId,
        LocalDate collectionDate,
        String applicantName,
        String address,
        String phone,
        String email,
        String putOutPlace,
        int totalItems,
        int totalFeeYen,
        Instant holdExpiresAt,
        String collectionResult,
        Instant collectionResultAt,
        Instant createdAt,
        Map<Integer, Integer> items) {
}
