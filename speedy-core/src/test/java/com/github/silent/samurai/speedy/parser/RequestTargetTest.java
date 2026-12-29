package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RequestTargetTest {

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(nullValues = "-", value = {
            "GET,     /speedy/v1/Product,              Product, GET_LIST",
            "HEAD,    /speedy/v1/Product,              Product, GET_LIST",
            "GET,     /speedy/v1/Product/,             Product, GET_LIST",
            "POST,    /speedy/v1/Product/$query,       Product, QUERY",
            "POST,    /speedy/v1/Product/%24query,     Product, QUERY",
            "POST,    /speedy/v1/Product/$aggregate,   Product, AGGREGATE",
            "POST,    /speedy/v1/Product/$create,      Product, CREATE",
            "PATCH,   /speedy/v1/Product/$update,      Product, UPDATE",
            "PUT,     /speedy/v1/Product/$update,      Product, REPLACE",
            "DELETE,  /speedy/v1/Product/$delete,      Product, DELETE",
            "GET,     /speedy/v1/$metadata,            -,       METADATA",
            // an application with a context path
            "GET,     /shop/speedy/v1/Product,         Product, GET_LIST",
            // nothing Speedy knows: the text of the URL must not come through
            "GET,     /speedy/v1/product,              -,       GET_LIST",
            "GET,     /speedy/v1/Made-up-42,           -,       GET_LIST",
            "GET,     /speedy/v1/x/speedy/v1/Product,  -,       -",
            "POST,    /speedy/v1/Product/$made-up,     Product, -",
            "POST,    /speedy/v1/Product/x/$create,    Product, -",
            "DELETE,  /speedy/v1/Product,              Product, -",
            "OPTIONS, /speedy/v1/Product,              Product, -",
            "GET,     /speedy/v1/,                     -,       -",
            "GET,     /speedy/v1/%zz,                  -,       -",
    })
    void readsEntityAndOperationFromMethodAndPath(String method, String uri, String entity, String operation) {
        MetaModel metaModel = mock(MetaModel.class);
        when(metaModel.hasEntityMetadata("Product")).thenReturn(true);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn(uri);

        RequestTarget target = RequestTarget.of(request, metaModel);

        assertThat(target.entity()).isEqualTo(entity);
        assertThat(target.operation() == null ? null : target.operation().name()).isEqualTo(operation);
    }
}
