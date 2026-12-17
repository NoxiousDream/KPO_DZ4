package vyshmarket.payments.error;

/** Исчерпаны попытки CAS — клиенту предлагается повторить запрос. */
public class ConcurrentUpdateException extends RuntimeException {
    public ConcurrentUpdateException(String message) {
        super(message);
    }
}