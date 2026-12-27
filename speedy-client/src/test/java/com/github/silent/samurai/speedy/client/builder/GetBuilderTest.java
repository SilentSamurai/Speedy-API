package com.github.silent.samurai.speedy.client.builder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.client.SpeedyResult;
import com.github.silent.samurai.speedy.client.internal.PathBuilder;
import com.github.silent.samurai.speedy.client.internal.RequestSender;
import com.github.silent.samurai.speedy.client.internal.ResponseParser;
import com.github.silent.samurai.speedy.client.transport.SpeedyRawResponse;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class GetBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PathBuilder paths = new PathBuilder("http://localhost:8080", "/speedy/v1/");
    private final ResponseParser parser = new ResponseParser(mapper);

    @Test
    void getWithoutKeyShouldNotIncludeQueryString() {
        AtomicReference<String> capturedUrl = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedUrl.set(request.url());
            return new SpeedyRawResponse(200, Collections.emptyMap(),
                    "{\"payload\":[],\"pageIndex\":0,\"pageSize\":10}");
        };

        GetBuilder builder = new GetBuilder("User", paths, sender, mapper, parser);
        builder.execute();
        assertFalse(capturedUrl.get().contains("?"));
    }

    @Test
    void getWithKeyShouldIncludeQueryString() {
        AtomicReference<String> capturedUrl = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedUrl.set(request.url());
            return new SpeedyRawResponse(200, Collections.emptyMap(),
                    "{\"payload\":[],\"pageIndex\":0,\"pageSize\":10}");
        };

        GetBuilder builder = new GetBuilder("User", paths, sender, mapper, parser);
        builder.key("id", "123").execute();
        assertTrue(capturedUrl.get().contains("id=123"));
    }

    private String urlFor(Consumer<GetBuilder> request) {
        AtomicReference<String> capturedUrl = new AtomicReference<>();
        GetBuilder builder = new GetBuilder("User", paths, sent -> {
            capturedUrl.set(sent.url());
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[],\"pageIndex\":0,\"pageSize\":10}");
        }, mapper, parser);
        request.accept(builder);
        builder.execute();
        return capturedUrl.get().substring("http://localhost:8080/speedy/v1/User".length());
    }

    @Test
    void valuesAreEncodedSoTheyCannotAlterTheUrl() {
        assertEquals("?name=R%26D%20%3D%2050%25%20%2B%20%231%3F", urlFor(get -> get.key("name", "R&D = 50% + #1?")));
        assertEquals("?at=2025-03-04T05%3A06%3A07%2B05%3A30", urlFor(get -> get.key("at", "2025-03-04T05:06:07+05:30")));
        assertEquals("?name=%C3%A9t%C3%A9&age=7", urlFor(get -> get.key("name", "\u00e9t\u00e9").key("age", 7)));
    }

    /// Text the server would read as syntax is quoted, so that a key always means the value given:
    /// a leading `$` is a field reference, enclosing quotes and outer spaces are dropped, and an
    /// empty value counts as missing.
    @Test
    void textThatLooksLikeSyntaxIsQuoted() {
        assertEquals("?name=%27%24cost%27", urlFor(get -> get.key("name", "$cost")));
        assertEquals("?name=%27%27quoted%27%27", urlFor(get -> get.key("name", "'quoted'")));
        assertEquals("?name=%27%20padded%20%27", urlFor(get -> get.key("name", " padded ")));
        assertEquals("?name=%27%27", urlFor(get -> get.key("name", "")));
        assertEquals("?name=O%27Neil", urlFor(get -> get.key("name", "O'Neil")));
    }

    @Test
    void dottedKeysReachTheAssociatedField() {
        assertEquals("?category.id=1&name=x", urlFor(get -> get.key("category.id", "1").key("name", "x")));
    }

    @Test
    void systemParametersFollowTheKeys() {
        assertEquals("?id=1&$select=id,name&$pageSize=5&$pageNo=2&$expand=Category,Category.Parent",
                urlFor(get -> get.key("id", 1).select("id", "name").pageSize(5).pageNo(2)
                        .expand("Category", "Category.Parent")));
    }

    @Test
    void executeShouldReturnResult() {
        RequestSender sender = request -> new SpeedyRawResponse(200, Collections.emptyMap(),
                "{\"payload\":[{\"id\":1}],\"pageIndex\":0,\"pageSize\":10}");

        GetBuilder builder = new GetBuilder("User", paths, sender, mapper, parser);
        SpeedyResult result = builder.key("id", 1).execute();
        assertNotNull(result);
        assertFalse(result.isEmpty());
    }
}
