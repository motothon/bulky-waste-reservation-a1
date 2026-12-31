package jp.kakuu.bulkywaste.application.support;

/** 探した申込・支払が無い（入口で 404 にする）。 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String what) {
        super(what + " not found");
    }
}
