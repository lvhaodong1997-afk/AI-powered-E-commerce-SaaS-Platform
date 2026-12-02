package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TkTiktokBusinessTokenInfoTest {

    @Test
    void postsTokenAndOrganicAppIdInJsonBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        server.createContext("/open_api/v1.3/tt_user/token_info/get/", exchange -> {
            try {
                method.set(exchange.getRequestMethod());
                body.set(exchange.getRequestBody().readAllBytes());
                byte[] response = "{\"code\":0,\"data\":{\"scopes\":[\"video.publish\"]}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        TkTiktokBusinessApiClient client = new TkTiktokBusinessApiClient() {
            @Override
            public String getClientId() {
                return "123456";
            }

            @Override
            HttpURLConnection openConnection(String url) throws IOException {
                assertEquals(TkTiktokBusinessApiClient.TOKEN_INFO_URL, url);
                return super.openConnection("http://127.0.0.1:" + server.getAddress().getPort()
                        + URI.create(url).getPath());
            }
        };
        server.start();
        try {
            assertEquals("video.publish", client.getTokenInfo("test-token").path("data").path("scopes").get(0).asText());
        } finally {
            server.stop(0);
        }

        assertEquals("POST", method.get());
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(mapper.readTree("{\"app_id\":\"123456\",\"access_token\":\"test-token\"}"),
                mapper.readTree(body.get()));
    }
}
