package org.bogomips.treasureInc.engine.messaging;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Where a reply is published. A request may name its own reply channel ({@code replyTo}, one per API instance:
 * {@code <replies>.<instance>}), so that only the instance waiting for it receives it; otherwise the reply goes to
 * the shared reply channel ({@code engine.channels.replies}), as before. Only a channel under the shared one is
 * accepted: a request cannot make the engine publish anywhere else (on the request channel, for instance).
 */
@ApplicationScoped
class ReplyRouting {

    private static final Logger LOG = Logger.getLogger(ReplyRouting.class);

    private final String replyChannel;

    ReplyRouting(@ConfigProperty(name = "engine.channels.replies") String replyChannel) {
        this.replyChannel = replyChannel;
    }

    /** The channel to publish the reply of a request on, given the replyTo it carries (null when none). */
    String channelFor(String replyTo) {
        if (replyTo == null) {
            return replyChannel;
        }
        if (replyTo.startsWith(replyChannel + ".") && replyTo.length() > replyChannel.length() + 1
                && replyTo.length() <= replyChannel.length() + 101) {
            return replyTo;
        }
        LOG.warnf("event=reply_to_refused replyTo=%s (not under %s)", replyTo, replyChannel);
        return replyChannel;
    }
}
