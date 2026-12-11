package network.ike.kourier.curator;

import java.util.Objects;
import java.util.UUID;

/**
 * What a person decides about a kourier that waits for the curator. Each decision is one move of
 * the curator in the kourier's dialog.
 */
public sealed interface Decision {

    /**
     * Accept a service's recommendation: the curator concedes it, and the kernel settles the
     * thread on its value.
     *
     * @param recommendation the UUID of the Recommendation semantic accepted
     */
    record Accept(UUID recommendation) implements Decision {

        /**
         * Checks the recommendation is named.
         *
         * @param recommendation the recommendation
         */
        public Accept {
            Objects.requireNonNull(recommendation, "recommendation");
        }
    }

    /**
     * Choose a disposition no service recommended: the curator asserts it. The kourier comes back
     * to the curator with that assertion first, to be accepted.
     *
     * @param disposition the mail disposition concept's UUID
     */
    record Choose(UUID disposition) implements Decision {

        /**
         * Checks the disposition is named.
         *
         * @param disposition the disposition
         */
        public Choose {
            Objects.requireNonNull(disposition, "disposition");
        }
    }

    /**
     * Dismiss every recommendation: the curator retracts each one that stands, and the kernel closes
     * the thread without a settled assertion.
     */
    record Dismiss() implements Decision {
    }

    /**
     * Ask the services again: the curator challenges a recommendation, with the person's reason.
     *
     * @param recommendation the UUID of the Recommendation semantic challenged
     * @param reason         why, in the person's words; it is encrypted like the message
     */
    record AskAgain(UUID recommendation, String reason) implements Decision {

        /**
         * Checks both are present.
         *
         * @param recommendation the recommendation
         * @param reason         the reason
         */
        public AskAgain {
            Objects.requireNonNull(recommendation, "recommendation");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
