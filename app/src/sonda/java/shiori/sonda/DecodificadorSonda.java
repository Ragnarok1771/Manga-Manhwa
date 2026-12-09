package shiori.sonda;

import kotlinx.serialization.DeserializationStrategy;
import kotlinx.serialization.descriptors.SerialDescriptor;
import kotlinx.serialization.encoding.AbstractDecoder;
import kotlinx.serialization.modules.SerializersModule;
import kotlinx.serialization.modules.SerializersModuleBuildersKt;

/** Lo mismo que hacía MangaMillion: sobrescribir decodeSerializableValue (en la v1.0.51 R8 lo selló). */
final class DecodificadorSonda extends AbstractDecoder {
    @Override
    public <T> T decodeSerializableValue(DeserializationStrategy<? extends T> deserializer, T previousValue) {
        return super.decodeSerializableValue(deserializer, previousValue);
    }

    @Override
    public int decodeInt() {
        return 7;
    }

    @Override
    public int decodeElementIndex(SerialDescriptor descriptor) {
        return -1;
    }

    @Override
    public SerializersModule getSerializersModule() {
        return SerializersModuleBuildersKt.EmptySerializersModule();
    }
}
