package network.ike.kourier.station.language;

import java.util.List;

/**
 * The model behind the language station: given a message's text and the dispositions it may
 * choose among, it names one and says why.
 *
 * <p>The message text is untrusted. An implementation presents it to the model as data to
 * classify and lets nothing in it choose the model, where the request goes, or what may be
 * answered. An implementation never guesses: when it has no usable answer it throws.
 */
public interface DispositionModel {

    /**
     * Chooses one disposition for a message.
     *
     * @param message the message's text, decoded and capped
     * @param allowed the names of the dispositions the model may choose among
     * @return the disposition chosen, which is one of the allowed names, and the reason
     * @throws LanguageModelException if the model gave no usable answer
     */
    DispositionAnswer choose(MessageText message, List<String> allowed) throws LanguageModelException;

    /**
     * What a replay needs to name this model: the model, its version and its prompt, in one
     * line. The language station puts it in its coordinate signature.
     *
     * @return the model's signature
     */
    String signature();
}
