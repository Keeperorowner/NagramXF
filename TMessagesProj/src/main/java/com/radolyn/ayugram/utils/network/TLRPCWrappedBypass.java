package com.radolyn.ayugram.utils.network;

import org.telegram.tgnet.InputSerializedData;
import org.telegram.tgnet.OutputSerializedData;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;

public class TLRPCWrappedBypass extends TLMethod<TLObject> {
    public final TLMethod<?> inner;

    public TLRPCWrappedBypass(TLMethod<?> inner) {
        this.inner = inner;
    }

    @Override
    public String getName() {
        return inner == null ? getClass().getSimpleName() : inner.getName();
    }

    @Override
    public void readParams(InputSerializedData stream, boolean exception) {
        if (inner != null) {
            inner.readParams(stream, exception);
        }
    }

    @Override
    public void serializeToStream(OutputSerializedData stream) {
        if (inner != null) {
            inner.serializeToStream(stream);
        }
    }

    @Override
    public TLObject deserializeResponseT(InputSerializedData stream, int constructor, boolean exception) {
        if (inner != null) {
            return inner.deserializeResponseT(stream, constructor, exception);
        }
        return null;
    }

    @Override
    public void freeResources() {
        if (inner != null) {
            inner.freeResources();
        }
    }

    @Override
    public int getObjectSize() {
        if (inner != null) {
            return inner.getObjectSize();
        }
        return super.getObjectSize();
    }
}
