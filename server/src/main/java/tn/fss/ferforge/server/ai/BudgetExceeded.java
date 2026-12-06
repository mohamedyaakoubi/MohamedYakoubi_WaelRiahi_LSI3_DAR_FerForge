package tn.fss.ferforge.server.ai;

/** A model call that is not made, because it could pass a cap or has no known price. The message gives the numbers. */
public final class BudgetExceeded extends RuntimeException {

    public BudgetExceeded(String message) {
        super(message);
    }
}
