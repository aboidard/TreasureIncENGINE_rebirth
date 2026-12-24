package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** What the dispatcher writes in its debug lines about the requests and the replies. */
class LogMaskingTest {

    private static final String KEY = "Ab3dEfGh1jKlMn0pQrStUvWxYz0123";
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void createUserReplyIsLoggedWithoutThePrivateKey() throws Exception {
        JsonNode reply = mapper.readTree("{\"status\":201,\"message\":\"Created\",\"payload\":{\"user\":"
                + "{\"id\":1,\"public_key\":\"12345678900\",\"private_key\":\"" + KEY + "\",\"money\":10000}}}");
        String line = RequestDispatcher.loggable(reply);
        assertFalse(line.contains(KEY), line);
        assertEquals("***", mapper.readTree(line).at("/payload/user/private_key").asText());
        assertEquals("12345678900", mapper.readTree(line).at("/payload/user/public_key").asText());
    }

    @Test
    void theBytesOfAPictureAreNotLogged() throws Exception {
        String line = RequestDispatcher.loggable(mapper.readTree("{\"mime\":\"image/png\",\"data\":\"iVBORw0KGgo=\"}"));
        assertFalse(line.contains("iVBOR"), line);
        assertEquals("(12 characters)", mapper.readTree(line).get("data").asText());
        // the healthcheck has an object there
        assertTrue(RequestDispatcher.loggable(mapper.readTree("{\"data\":{\"x\":\"kept\"}}")).contains("kept"));
    }

    @Test
    void everySpellingOfTheKeyIsMasked() throws Exception {
        JsonNode params = mapper.readTree("{\"user\":\"12345678900\",\"private_key\":\"" + KEY + "\",\"privateKey\":\""
                + KEY + "\",\"X-PRIVATE-KEY\":\"" + KEY + "\",\"keyHash\":\"h\",\"list\":[{\"token\":\"t\"}]}");
        String line = RequestDispatcher.loggable(params);
        assertFalse(line.contains(KEY), line);
        assertFalse(line.contains("\"h\""), line);
        assertTrue(line.contains("12345678900"), line);
    }
}
