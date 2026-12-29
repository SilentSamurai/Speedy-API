package com.github.silent.samurai.speedy.io;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// In XML, an object with one entry looks like an array with one element. What the request is about must
/// decide which of the two it is.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class XmlSingleEntryTest {

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {
            "<root><where><id>1</id></where></root>",
            "<root><where><id><eq>1</eq></id></where></root>",
            "<root><where><and><entity><id>1</id></entity></and></where></root>"})
    void aQueryWithOneClause(String query) throws Exception {
        send("/Category/$query", query)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload", hasSize(1)))
                .andExpect(jsonPath("$.payload[0].id").value("1"));
    }

    @Test
    void otherClausesAlone() throws Exception {
        send("/Category/$query", "<root><page><size>1</size></page></root>")
                .andExpect(status().isOk()).andExpect(jsonPath("$.payload", hasSize(1)));
        send("/Category/$query", "<root><orderBy><name>DESC</name></orderBy></root>").andExpect(status().isOk());
        send("/Category/$query", "<root><select><item>name</item></select></root>")
                .andExpect(status().isOk()).andExpect(jsonPath("$.payload[0].id").doesNotExist());
        send("/Category/$query", "<root/>").andExpect(status().isOk());
        send("/Category/$aggregate", "<root><aggregate><all><function>count</function></all></aggregate></root>")
                .andExpect(status().isOk()).andExpect(jsonPath("$.payload", hasSize(1)));
    }

    /// The key of the linked row was taken for the key of the new one.
    @Test
    void aRowWithOnlyALink() throws Exception {
        SpeedyTest speedy = SpeedyTest.mockMvc(mockMvc);
        String target = speedy.create("PkUuidTest").field("name", "xml-link").execute().expectOk().jsonPath("$.payload[0].id");
        String row = "<productId><id>" + target + "</id></productId>";

        for (String body : new String[]{"<root>" + row + "</root>", "<root><entity>" + row + "</entity></root>",
                "<root><SuffixedFkEntity>" + row + "</SuffixedFkEntity></root>"}) {
            send("/SuffixedFkEntity/$create", body).andExpect(status().isOk());

            var created = speedy.get("SuffixedFkEntity").key("productId.id", target).execute().expectOk()
                    .expectJsonPath("$.payload", hasSize(1));
            speedy.delete("SuffixedFkEntity").key("id", created.jsonPath("$.payload[0].id")).execute().expectOk();
        }
        speedy.delete("PkUuidTest").key("id", target).execute().expectOk();
    }

    /// Several elements are several rows, also if they are called like a field. Product takes only one row
    /// per request, so the refusal tells how they were read.
    @Test
    void severalElementsAreSeveralRows() throws Exception {
        String row = "<category><name>x</name><category><id>1</id></category></category>";
        send("/Product/$create", "<root>" + row + row + "</root>").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Bulk create is disabled for entity 'Product'"));
    }

    /// Not only in XML: an expanded entity without a selected field used to be an empty object.
    @Test
    void anExpandedEntityWithoutSelectedFieldsIsItsKey() {
        SpeedyTest.mockMvc(mockMvc).get("Product").key("id", "1").select("category").expand("Category").execute()
                .expectOk().expectJsonPath("$.payload[0].category.id", equalTo("1"))
                .expectJsonPathDoesNotExist("$.payload[0].category.name");
        SpeedyTest.mockMvc(mockMvc).get("Product").key("id", "1").select("category", "name").expand("Category").execute()
                .expectOk().expectJsonPathDoesNotExist("$.payload[0].category.id")
                .expectJsonPathExists("$.payload[0].category.name");
    }

    private ResultActions send(String path, String xml) throws Exception {
        return mockMvc.perform(post(URI.create(SpeedyConstants.URI + path))
                .contentType("application/xml").accept("application/json").content(xml));
    }
}
