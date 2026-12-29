package com.github.silent.samurai.speedy.interfaces.request;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.NotImplementedException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.response.SpeedyResponseWriter;

import java.math.BigDecimal;

/// Passive, pull-based token source for request-body parsing — the read-counterpart
/// of {@link SpeedyResponseWriter}.
///
/// The shared {@code StructureToSpeedy} and {@code WalkingRequestParser} (both
/// format-agnostic) **drive the loop** and **pull** tokens from this interface; a
/// format module (JSON, XML, YAML, …) implements it over its own streaming parser
/// (e.g. a Jackson {@code JsonParser}) so there is no document tree and no per-node
/// wrapper allocation. This mirrors the write side, where the core walker pushes
/// tokens at the passive {@link SpeedyResponseWriter} sink — the core drives in both
/// directions and the format module is always the dumb token port.
///
/// ## Token protocol
/// {@link #begin()} positions on the document root and returns its {@link Kind}.
/// Within an object, repeated {@link #nextField(EntityMetadata)} yields each field and advances
/// onto its value token; within an array, repeated {@link #nextElement()} advances onto
/// each element. Once positioned on a value token the caller makes **exactly one** value
/// call — {@link #readField}, a nested object/array traversal, or {@link #skipValue} — the
/// read mirror of the writer's "each field is followed by exactly one value". Leaf
/// decoding lives here (mirroring {@link SpeedyResponseWriter#writeLeaf}); there is
/// deliberately no separate value-decoder.
public interface StructureReader extends AutoCloseable {

    /// Structural kind of value token.
    enum Kind {OBJECT, ARRAY, VALUE, NULL}

    /// Advances to the document root token and returns its kind, or {@code null}
    /// if the body is empty.
    Kind begin() throws SpeedyHttpException;

    /// As {@link #begin()}, for a document that can only be an object. A format in which an object with
    /// one entry looks like an array with one element, such as XML, uses this to tell them apart.
    default Kind beginObject() throws SpeedyHttpException {
        return begin();
    }

    /// As {@link #begin()}, for a document that is one row of the entity or an array of rows. The names of
    /// its fields tell the two apart where the format alone cannot.
    default Kind beginRows(EntityMetadata entityMetadata) throws SpeedyHttpException {
        return begin();
    }

    /// Kind of the current value token (root, field value, or array element).
    Kind currentKind() throws SpeedyHttpException;

    /// Within the current object, advances to the next field that maps to a known field of
    /// {@code entityMetadata}, resolving it (by name, number, …) and positioning on its
    /// value token. A field the metadata doesn't know goes to {@link #skipUnknownField}. Returns
    /// {@code null} at the end of the object.
    ///
    /// Passing the entity metadata is what makes the port format-agnostic about identity:
    /// a self-describing format resolves the wire name to a {@link FieldMetadata}, while a
    /// schema-driven format (e.g. protobuf) resolves a wire field-number instead.
    FieldMetadata nextField(EntityMetadata entityMetadata) throws SpeedyHttpException;

    /// Passes over the current value, whose name is no field of the entity, or refuses it.
    ///
    /// A misspelled name must not be ignored: the caller would be told that the row is saved, although
    /// the value is not in it, and a PUT would even clear the field that was meant. Only null is passed
    /// over, because it counts as not sent for the fields there are, too.
    default void skipUnknownField(EntityMetadata entityMetadata, String name) throws SpeedyHttpException {
        if (currentKind() != Kind.NULL) {
            throw new BadRequestException("Unknown field '" + name + "' on entity '" + entityMetadata.getName() + "'");
        }
        skipValue();
    }

    /// Within the current object, advances to the next field and returns its **raw** wire key,
    /// positioning on its value token; returns {@code null} at the end of the object.
    ///
    /// Unlike {@link #nextField(EntityMetadata)}, this resolves nothing and skips nothing — it
    /// is used by the query parser, whose keys are framework markers ({@code $where},
    /// {@code $or}, operator symbols) and field names alike, not just entity fields.
    String nextKey() throws SpeedyHttpException;

    /// Within the current array, advances to the next element and returns its kind,
    /// or {@code null} at the end of the array.
    Kind nextElement() throws SpeedyHttpException;

    /// Decodes the current scalar value token into a {@link SpeedyValue} of the field's
    /// type ({@code field.getValueType()}) — the read mirror of
    /// {@link SpeedyResponseWriter#writeLeaf}. A null token yields a null {@link SpeedyValue}.
    SpeedyValue readField(FieldMetadata field) throws SpeedyHttpException;

    /// The current scalar value token as a {@link String} **only if it is a string token**,
    /// otherwise {@code null}. Used by the query parser for framework scalars that have no
    /// {@link FieldMetadata} (order direction, {@code $expand}/{@code $select} entries) and to
    /// distinguish a {@code $field} reference / {@code $isnull} shorthand from a literal —
    /// peeking does not advance the cursor, so a literal can still be {@link #readField}'d after.
    String textValue() throws SpeedyHttpException;

    /// The current scalar value token as an {@code int} (framework scalars such as
    /// {@code $page.$index} / {@code $size}).
    int intValue() throws SpeedyHttpException;

    /// The current scalar value token as an exact number, for a number that belongs to no field (the
    /// values in {@code $having}). Refuses a token that is no number.
    default BigDecimal decimalValue() throws SpeedyHttpException {
        throw new NotImplementedException("Numbers without a field are not supported by this format");
    }

    /// The current scalar value token as a {@code boolean} (the {@code $isnull}/{@code $isnotnull}
    /// operator value).
    boolean boolValue() throws SpeedyHttpException;

    /// Whether the current scalar value token is a boolean — for validating that
    /// {@code $isnull}/{@code $isnotnull} was given a boolean.
    boolean isBoolValue() throws SpeedyHttpException;

    /// Skips the current value and any subtree.
    void skipValue() throws SpeedyHttpException;

    @Override
    void close();
}
