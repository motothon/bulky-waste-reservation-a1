package jp.kakuu.bulkywaste.web.resident;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * 申込の画面の入力（3.1）。住民と職員の代理入力で同じ形。全角の数字・英字は半角にそろえてから確かめる
 * （電話番号は DB の CHECK と同じ「半角数字とハイフンで 10〜13 文字」）。
 */
public class ApplyForm {

    @NotNull(message = "町名を選んでください")
    private Integer townId;

    @NotNull(message = "収集日を選んでください")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate collectionDate;

    private Map<Integer, Integer> qty = new HashMap<>();

    @NotBlank(message = "氏名を入れてください")
    @Size(max = 100, message = "氏名は 100 文字までです")
    private String applicantName;

    @NotBlank(message = "番地を入れてください")
    @Size(max = 200, message = "番地は 200 文字までです")
    private String address;

    @NotBlank(message = "電話番号を入れてください")
    @Pattern(regexp = "^[0-9-]{10,13}$", message = "電話番号は数字とハイフンで 10〜13 文字で入れてください")
    private String phone;

    @NotBlank(message = "メールアドレスを入れてください（支払いの案内を送ります）")
    @Size(max = 254, message = "メールアドレスが長すぎます")
    @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "メールアドレスの形が正しくありません")
    private String email;

    @NotBlank(message = "出す場所を入れてください")
    @Size(max = 100, message = "出す場所は 100 文字までです")
    private String putOutPlace;

    static String normalize(String value) {
        return value == null ? null : Normalizer.normalize(value, Normalizer.Form.NFKC).strip();
    }

    public ReservationService.Application toApplication() {
        Map<Integer, Integer> quantities = new HashMap<>();
        qty.forEach((item, n) -> {
            if (n != null) {
                quantities.put(item, n);
            }
        });
        return new ReservationService.Application(townId, collectionDate, quantities, applicantName, address, phone, email,
                putOutPlace);
    }

    public Integer getTownId() {
        return townId;
    }

    public void setTownId(Integer townId) {
        this.townId = townId;
    }

    public LocalDate getCollectionDate() {
        return collectionDate;
    }

    public void setCollectionDate(LocalDate collectionDate) {
        this.collectionDate = collectionDate;
    }

    public Map<Integer, Integer> getQty() {
        return qty;
    }

    public void setQty(Map<Integer, Integer> qty) {
        this.qty = qty;
    }

    public String getApplicantName() {
        return applicantName;
    }

    public void setApplicantName(String applicantName) {
        this.applicantName = normalize(applicantName);
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = normalize(address);
    }

    public String getPhone() {
        return phone;
    }

    /** 全角の数字・ハイフン類を半角にし、空白を取り除く。 */
    public void setPhone(String phone) {
        String n = normalize(phone);
        this.phone = n == null ? null : n.replaceAll("[\\s]", "").replaceAll("[‐－―ー−]", "-");
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = normalize(email);
    }

    public String getPutOutPlace() {
        return putOutPlace;
    }

    public void setPutOutPlace(String putOutPlace) {
        this.putOutPlace = normalize(putOutPlace);
    }
}
