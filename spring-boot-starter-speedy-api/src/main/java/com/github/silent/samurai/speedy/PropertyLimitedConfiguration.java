package com.github.silent.samurai.speedy;

import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;
import org.springframework.util.unit.DataSize;

/// The application's {@link ISpeedyConfiguration} with the request limits that were set as
/// {@code speedy.api.*} properties laid over it. A limit without a property, and everything that is
/// not a limit, comes from the application's configuration.
@RequiredArgsConstructor
class PropertyLimitedConfiguration implements ISpeedyConfiguration {

    @Delegate(excludes = Limits.class)
    private final ISpeedyConfiguration delegate;

    private final DataSize maxRequestBodySize;
    private final Integer maxQueryStringLength;
    private final Integer maxFilterCount;

    @Override
    public long getMaxRequestBodySize() {
        return maxRequestBodySize != null ? maxRequestBodySize.toBytes() : delegate.getMaxRequestBodySize();
    }

    @Override
    public int getMaxQueryStringLength() {
        return maxQueryStringLength != null ? maxQueryStringLength : delegate.getMaxQueryStringLength();
    }

    @Override
    public int getMaxFilterCount() {
        return maxFilterCount != null ? maxFilterCount : delegate.getMaxFilterCount();
    }

    private interface Limits {
        long getMaxRequestBodySize();

        int getMaxQueryStringLength();

        int getMaxFilterCount();
    }
}
