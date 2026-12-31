package jp.kakuu.bulkywaste.application.support;

/** 操作した人（監査ログの「だれが」、6 章）。職員と業者はログインした利用者の id を持つ。 */
public record Actor(Type type, Long userId) {

    public enum Type { RESIDENT, STAFF, VENDOR, SYSTEM, PAYMENT_PROVIDER }

    public Actor {
        if ((type == Type.STAFF || type == Type.VENDOR) != (userId != null)) {
            throw new IllegalArgumentException("職員・業者だけが利用者 id を持つ: " + type);
        }
    }

    public static Actor resident() {
        return new Actor(Type.RESIDENT, null);
    }

    public static Actor staff(long userId) {
        return new Actor(Type.STAFF, userId);
    }

    public static Actor vendor(long userId) {
        return new Actor(Type.VENDOR, userId);
    }

    public static Actor system() {
        return new Actor(Type.SYSTEM, null);
    }

    public static Actor paymentProvider() {
        return new Actor(Type.PAYMENT_PROVIDER, null);
    }

    public boolean isStaff() {
        return type == Type.STAFF;
    }
}
