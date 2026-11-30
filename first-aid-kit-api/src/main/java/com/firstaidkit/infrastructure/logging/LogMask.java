package com.firstaidkit.infrastructure.logging;

/**
 * An email address as it may appear in a log line: the first letter and the domain, {@code j***@gmail.com}.
 *
 * <p>Logs leave the database's protection — they are kept, copied and read by whoever looks into the
 * server — so a full address there is personal data processed for no purpose (GDPR art. 5). The masked
 * form still tells two accounts apart while debugging and says which provider refused a mail. The same
 * format as the sibling apps' {@code MailDispatcher.maskAddress}.
 */
public final class LogMask {

    private LogMask() {}

    public static String email(String address) {
        if (address == null) {
            return "null";
        }
        int at = address.lastIndexOf('@');
        if (at <= 0) {
            return "***";
        }
        return address.charAt(0) + "***" + address.substring(at);
    }
}
