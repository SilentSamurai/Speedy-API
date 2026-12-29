package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.enums.SpeedyHttpMethod;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourcePathTest {

    /// The whole list: of all methods on all paths, only these are operations.
    @Test
    void onlyTheseAreOperations() {
        List<String> accepted = new ArrayList<>();
        for (String path : List.of("", "/", "/$metadata", "/$query", "/Product", "/Product/$query", "/Product/$aggregate",
                "/Product/$create", "/Product/$update", "/Product/$delete", "/Product/$metadata", "/Product/$count",
                "/Product/1")) {
            for (SpeedyHttpMethod method : SpeedyHttpMethod.values()) {
                SpeedyRequestType operation = operation(method, "/speedy/v1" + path);
                if (operation != null) {
                    accepted.add(method + " " + path + " " + operation);
                }
            }
        }

        assertThat(accepted).containsExactlyInAnyOrder(
                "GET /$metadata METADATA",
                "GET /$query GET_LIST", // an entity of that name, which does not exist
                "GET /Product GET_LIST",
                "GET /Product/$metadata METADATA",
                "POST /Product/$query QUERY",
                "POST /Product/$aggregate AGGREGATE",
                "POST /Product/$create CREATE",
                "PATCH /Product/$update UPDATE",
                "PUT /Product/$update REPLACE",
                "DELETE /Product/$delete DELETE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/x/$create", "/$create/", "/$create/x", "//$create", "/$create;x=1", "/x%2F$create",
            "/$CREATE", "/$create%20", "/$create%2F"})
    void anythingAroundTheOperationIsRefused(String rest) {
        assertThat(operation(SpeedyHttpMethod.POST, "/speedy/v1/Product" + rest)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "/speedy/v1/Product,                    Product",
            "/speedy/v1/Product/,                   Product",
            "/speedy/v1/%50roduct,                  Product",
            "/speedy/v1/Product?a=/speedy/v1/Other, Product",
            "/shop/speedy/v1/Product,               Product",
            "/shop/api/speedy/v1/Product,           Product",
    })
    void findsTheEntity(String uri, String entity) {
        assertThat(ResourcePath.of(uri)).isEqualTo(new ResourcePath(entity, ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/speedy/v1/$metadata", "/speedy/v1/%24metadata", "/shop/speedy/v1/$metadata",
            "/speedy/v1/$metadata?x=/speedy/v1/Product"})
    void metadataIsNoEntity(String uri) {
        assertThat(ResourcePath.of(uri)).isEqualTo(new ResourcePath(null, ""));
    }

    @Test
    void theRefusalNamesThePathsThereAre() {
        assertThatThrownBy(() -> ResourcePath.of("/speedy/v1/Product/1").operation(SpeedyHttpMethod.GET))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Unknown path for a GET request; it must be /$metadata or /{Entity} or /{Entity}/$metadata");
        assertThatThrownBy(() -> ResourcePath.of("/speedy/v1/Product").operation(SpeedyHttpMethod.DELETE))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Unknown path for a DELETE request; it must be /{Entity}/$delete");
    }

    private static SpeedyRequestType operation(SpeedyHttpMethod method, String uri) {
        try {
            return ResourcePath.of(uri).operation(method);
        } catch (BadRequestException e) {
            return null;
        }
    }
}
