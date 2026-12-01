package org.legstar.cobol.converter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.util.*;
import org.legstar.cobol.annotation.*;
import org.legstar.cobol.model.Copybook;
import org.legstar.cobol.io.CobolOutputStream;

/** Maps a COBOL DTO to the raw buffer supplied to ECI (without a record header).
 * Configure the instance before use; do not mutate its configuration concurrently.
 */
public final class MainframeMapper {
    private final CobolConverterConfig config;
    private final CobolClassInfo classInfo = new CobolClassInfoReflect();

    public MainframeMapper() {
        this.config = null;
    }

    public MainframeMapper(CobolConverterConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    private CobolConverterConfig configFor(Class<?> type) {
        if (config != null) return config;
        var encoding = type.getAnnotation(CobolEncoding.class);
        if (encoding == null) return CobolBeanConverterConfig.ebcdic();
        return new CobolBeanConverterConfig(encoding.hostCharsetName())
                .setRightPadCobolAlphanumWithSpaces(encoding.rightPadCobolAlphanumWithSpaces())
                .setTruncateHostStringsTrailingSpaces(encoding.truncateHostStringsTrailingSpaces());
    }

    public byte[] encode(Copybook dto) throws IOException {
        Objects.requireNonNull(dto, "dto");
        Object prepared = prepareGroup(dto, dto.getClass(), new HashMap<>(), new HashSet<>(), dto.getClass().getSimpleName());
        validate(prepared, dto.getClass().getSimpleName(), new HashMap<>(),
                Collections.newSetFromMap(new IdentityHashMap<>()));
        var buffer = new ByteArrayOutputStream();
        try (var output = new CobolOutputStream(buffer)) {
            new CobolBeanSerializer(new CobolPrimitiveConverter(configFor(dto.getClass())), classInfo).serialize(output, prepared);
        }
        return buffer.toByteArray();
    }

    /** Updates the supplied DTO in place. On any exception discard the DTO:
     * earlier fields may already have been updated. Setter failures retain their cause.
     * @throws IllegalArgumentException for invalid data, layout or setter failures
     */
    public void decodeInto(byte[] output, Copybook dto) {
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(dto, "dto");
        var input = new java.io.ByteArrayInputStream(output);
        readGroup(input, dto, dto.getClass().getSimpleName(), new HashMap<>(),
                new CobolPrimitiveConverter(configFor(dto.getClass())));
        if (input.available() != 0) {
            throw invalid(dto.getClass().getSimpleName(), input.available() + " unexpected trailing bytes");
        }
    }

    private void readGroup(java.io.ByteArrayInputStream input, Object bean, String path,
            Map<String, BigDecimal> counters, CobolPrimitiveConverter converter) {
        if (!(classInfo.getCobolItemType(bean.getClass()) instanceof CobolGroup)) {
            throw invalid(path, "expected COBOL group; REDEFINES is deferred");
        }
        for (var field : classInfo.fieldInfos(bean.getClass())) {
            String fieldPath = path + "." + field.name();
            try {
                Object value;
                var array = field.cobolArray();
                if (array != null) {
                    int length = occursLength(array, counters, fieldPath);
                    Class<?> type = field.javaType().getComponentType();
                    value = Array.newInstance(type, length);
                    // Assign through the setter after all array elements are decoded.
                    for (int i = 0; i < length; i++) {
                        Array.set(value, i, readItem(input, field.cobolItemType(), type, null,
                                fieldPath + "[" + i + "]", counters, converter));
                    }
                } else {
                    Object existing = field.cobolItemType() instanceof CobolGroup
                            ? field.getter().invoke(bean) : null;
                    value = readItem(input, field.cobolItemType(), field.javaType(), existing,
                            fieldPath, counters, converter);
                }
                field.setter().invoke(bean, value);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new IllegalArgumentException(fieldPath + ": accessor rejected value", e.getCause());
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalArgumentException(fieldPath + ": " + e.getMessage(), e);
            }
        }
    }

    private Object readItem(java.io.ByteArrayInputStream input, java.lang.annotation.Annotation item,
            Class<?> type, Object existing, String path, Map<String, BigDecimal> counters,
            CobolPrimitiveConverter converter) {
        try {
            if (item instanceof CobolGroup) {
                Object group = existing == null ? classInfo.newInstance(type) : existing;
                readGroup(input, group, path, counters, converter);
                return group;
            }
            if (item instanceof CobolChoice choice) {
                return readChoice(input, type, choice, path, counters, converter);
            }
            int size = primitiveSize(item, path);
            if (input.available() < size) throw invalid(path, "truncated buffer: requires " + size + " bytes, remaining " + input.available());
            Object value;

            if (item instanceof CobolString n) value = converter.toJava(input, n, type);
            else if (item instanceof CobolBinaryNumber n) {
                value = converter.toJava(input, n, type);
            } else if (item instanceof CobolPackedDecimal n) {
                value = converter.toJava(input, n, type);
            } else if (item instanceof CobolZonedDecimal n) {
                value = converter.toJava(input, n, type);
            } else if (item instanceof CobolFloat n) value = converter.toJava(input, n, type);
            else value = converter.toJava(input, (CobolDouble) item, type);
            recordCounter(item, value, counters);
            if (value instanceof String text && text.chars().allMatch(c -> c == ' ')) return null;
            return value;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(path + ": " + e.getMessage(), e);
        }
    }

    private int primitiveSize(java.lang.annotation.Annotation item, String path) {
        int size;
        if (item instanceof CobolString n) size = n.charNum();
        else if (item instanceof CobolBinaryNumber n) size = org.legstar.cobol.utils.BytesLenUtils.binaryNumberByteLen(n.totalDigits());
        else if (item instanceof CobolPackedDecimal n) size = org.legstar.cobol.utils.BytesLenUtils.packedDecimalByteLen(n.totalDigits());
        else if (item instanceof CobolZonedDecimal n) size = org.legstar.cobol.utils.BytesLenUtils.zonedDecimalByteLen(n.totalDigits(), n.signSeparate());
        else if (item instanceof CobolFloat) size = 4;
        else if (item instanceof CobolDouble) size = 8;
        else throw invalid(path, "unsupported COBOL type");
        return size;
    }

    // Fixed-width elementary overlays have one physical slot. Keep one active Java view.
    private CobolFieldInfo[] alternatives(Class<?> type, CobolChoice choice, String path) {
        var fields = classInfo.fieldInfos(type);
        if (fields.length == 0) throw invalid(path, "empty REDEFINES");
        for (var field : fields) {
            if (field.cobolArray() != null || primitiveSize(field.cobolItemType(), path) != choice.maxBytesLen()) {
                throw invalid(path, "REDEFINES requires equal-width elementary alternatives");
            }
        }
        return fields;
    }

    private int occursLength(CobolArray array, Map<String, BigDecimal> counters, String path) {
        if (array.dependingOn().isBlank()) return array.maxOccurs();
        BigDecimal counter = counters.get(array.dependingOn());
        if (counter == null) throw invalid(path, "missing counter " + array.dependingOn());
        int length = counter.intValueExact();
        if (length < array.minOccurs() || length > array.maxOccurs()) {
            throw invalid(path, "OCCURS count outside allowed range: " + length);
        }
        return length;
    }

    private void recordCounter(java.lang.annotation.Annotation item, Object value, Map<String, BigDecimal> counters) {
        String name;
        if (item instanceof CobolBinaryNumber n && n.odoObject()) name = n.cobolName();
        else if (item instanceof CobolPackedDecimal n && n.odoObject()) name = n.cobolName();
        else if (item instanceof CobolZonedDecimal n && n.odoObject()) name = n.cobolName();
        else return;
        counters.put(name, value == null ? BigDecimal.ZERO
                : value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString()));
    }

    private Object prepareArray(Object value, CobolFieldInfo field, String childPath,
            Map<String, BigDecimal> counters, Set<Class<?>> pathTypes) throws ReflectiveOperationException {
        var array = field.cobolArray();
        var item = field.cobolItemType();
        int length = occursLength(array, counters, childPath);
        if (value != null && Array.getLength(value) != length) {
            throw invalid(childPath, "length " + Array.getLength(value) + " differs from expected " + length
                    + " for OCCURS " + array.dependingOn());
        }
        Class<?> elementType = field.javaType().getComponentType();
        Object values = Array.newInstance(elementType, length);
        for (int i = 0; i < length; i++) {
            Object element = value == null ? null : Array.get(value, i);
            Array.set(values, i, item instanceof CobolChoice
                    ? prepareChoice(element, elementType, childPath + "[" + i + "]", counters, pathTypes)
                    : item instanceof CobolGroup
                    ? prepareGroup(element, elementType, counters, pathTypes, childPath + "[" + i + "]")
                    : element == null ? primitiveDefault(elementType) : element);
        }
        return values;
    }

    private Object prepareChoice(Object source, Class<?> type, String path,
            Map<String, BigDecimal> counters, Set<Class<?>> pathTypes) throws ReflectiveOperationException {
        var fields = classInfo.fieldInfos(type);
        if (fields.length == 0) throw invalid(path, "empty REDEFINES");
        CobolFieldInfo selected = fields[0];
        Object value = null;
        for (var field : fields) {
            if (source == null) continue;
            Object candidate = field.getter().invoke(source);
            if (candidate == null) continue;
            if (value != null) throw invalid(path, "multiple active REDEFINES alternatives");
            selected = field;
            value = candidate;
        }
        String childPath = path + "." + selected.name();
        if (selected.cobolArray() != null) {
            value = prepareArray(value, selected, childPath, counters, pathTypes);
        } else if (selected.cobolItemType() instanceof CobolGroup) {
            value = prepareGroup(value, selected.javaType(), counters, pathTypes, childPath);
        } else if (value == null) {
            value = primitiveDefault(selected.javaType());
        }
        Object result = classInfo.newInstance(type);
        selected.setter().invoke(result, value);
        if (selected.cobolArray() == null) recordCounter(selected.cobolItemType(), value, counters);
        return result;
    }

    private Object readChoice(java.io.ByteArrayInputStream input, Class<?> type, CobolChoice choice, String path,
            Map<String, BigDecimal> counters, CobolPrimitiveConverter converter) {
        var fields = alternatives(type, choice, path);
        int size = choice.maxBytesLen();
        if (input.available() < size) throw invalid(path, "truncated REDEFINES");
        byte[] slot = new byte[size];
        input.read(slot, 0, size);
        // COBOL supplies no discriminator. Prefer the first lossless interpretation in declaration order.
        for (var field : fields) {
            var trialCounters = new HashMap<String, BigDecimal>();
            try {
                Object value = readItem(new java.io.ByteArrayInputStream(slot), field.cobolItemType(),
                        field.javaType(), null, path, trialCounters, converter);
                var result = classInfo.newInstance(type);
                field.setter().invoke(result, value == null ? primitiveDefault(field.javaType()) : value);
                Object stored = field.getter().invoke(result);
                if (stored == null || !Arrays.equals(slot, converter.encodeElementary(field.cobolItemType(), stored))) continue;
                counters.putAll(trialCounters);
                return result;
            } catch (IllegalArgumentException | CobolPrimitiveConverterException e) {
                // The bytes may be valid in a later view.
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException(path + ": cannot materialize REDEFINES", e);
            }
        }
        throw invalid(path, "no lossless REDEFINES alternative");
    }

    /** Prepare defaults without changing the caller's DTO. */
    private Object prepareGroup(Object source, Class<?> type, Map<String, BigDecimal> counters,
            Set<Class<?>> pathTypes, String path) {
        if (!pathTypes.add(type)) throw invalid(path, "recursive COBOL group layout");
        try {
            if (!(classInfo.getCobolItemType(type) instanceof CobolGroup)) throw invalid(path, "expected COBOL group");
            Object copy = classInfo.newInstance(type);
            for (var field : classInfo.fieldInfos(type)) {
                String childPath = path + "." + field.name();
                try {
                    Object value = source == null ? null : field.getter().invoke(source);
                    var item = field.cobolItemType();
                    var array = field.cobolArray();
                    if (item instanceof CobolChoice choice && array == null) {
                        field.setter().invoke(copy, prepareChoice(value, field.javaType(), childPath, counters, pathTypes));
                        continue;
                    }
                    if (array != null) {
                        value = prepareArray(value, field, childPath, counters, pathTypes);
                    } else if (item instanceof CobolGroup) {
                        value = prepareGroup(value, field.javaType(), counters, pathTypes, childPath);
                    } else {
                        recordCounter(item, value, counters);
                    }
                    field.setter().invoke(copy, value);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw new IllegalArgumentException(childPath + ": accessor failed", e.getCause());
                } catch (ReflectiveOperationException | RuntimeException e) {
                    throw new IllegalArgumentException(childPath + ": " + e.getMessage(), e);
                }
            }
            return copy;
        } finally {
            pathTypes.remove(type);
        }
    }

    private Object primitiveDefault(Class<?> type) {
        if (type == String.class) return "";
        if (type == Short.class || type == short.class) return (short) 0;
        if (type == Integer.class || type == int.class) return 0;
        if (type == Long.class || type == long.class) return 0L;
        if (type == Float.class || type == float.class) return 0F;
        if (type == Double.class || type == double.class) return 0D;
        if (type == BigDecimal.class) return BigDecimal.ZERO;
        throw new IllegalArgumentException("Unsupported primitive type " + type.getName());
    }

    private void validate(Object bean, String path, Map<String, BigDecimal> inherited, Set<Object> active) {
        if (bean == null) throw invalid(path, "initialize the group before encoding");
        var layout = classInfo.getCobolItemType(bean.getClass());
        if (!(layout instanceof CobolGroup || layout instanceof CobolChoice)) {
            throw invalid(path, "expected COBOL group or choice");
        }
        if (!active.add(bean)) throw invalid(path, "cyclic group reference");
        var counters = inherited;
        try {
            for (var field : classInfo.fieldInfos(bean.getClass())) {
                String fieldPath = path + "." + field.name();
                Object value;
                try {
                    value = field.getter().invoke(bean);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalArgumentException(fieldPath + ": getter failed", e);
                }
                if (layout instanceof CobolChoice && value == null) continue;
                var item = field.cobolItemType();
                var array = field.cobolArray();
                if (array != null) {
                    // Require explicit arrays so the actual ODO length is unambiguous.
                    if (value == null) throw invalid(fieldPath, "initialize the OCCURS array before encoding");
                    int length = Array.getLength(value);
                    boolean variable = !array.dependingOn().isBlank();
                    int min = variable ? array.minOccurs() : array.maxOccurs();
                    if (length < min || length > array.maxOccurs()) {
                        throw invalid(fieldPath, "array length " + length + " outside " + min + ".." + array.maxOccurs());
                    }
                    if (variable) {
                        BigDecimal count = counters.get(array.dependingOn());
                        if (count == null || count.compareTo(BigDecimal.valueOf(length)) != 0) {
                            throw invalid(fieldPath, "length " + length + " differs from " + array.dependingOn() + "=" + count);
                        }
                    }
                    for (int i = 0; i < length; i++) {
                        Object element = Array.get(value, i);
                        String elementPath = fieldPath + "[" + i + "]";
                        if (element == null) throw invalid(elementPath, "null OCCURS element");
                        if (item instanceof CobolGroup || item instanceof CobolChoice) validate(element, elementPath, counters, active);
                    }
                } else if (item instanceof CobolGroup || item instanceof CobolChoice) {
                    validate(value, fieldPath, counters, active);
                } else {
                        recordCounter(item, value, counters);
                }
            }
        } finally {
            active.remove(bean);
        }
    }

    private IllegalArgumentException invalid(String path, String message) {
        return new IllegalArgumentException(path + ": " + message);
    }
}
