package shiori.sonda;

import java.io.IOException;

import okio.Buffer;
import okio.ForwardingSource;
import okio.Source;

final class FuenteOkioSonda extends ForwardingSource {
    FuenteOkioSonda(Source delegate) {
        super(delegate);
    }

    @Override
    public long read(Buffer sink, long byteCount) throws IOException {
        return super.read(sink, byteCount);
    }
}
