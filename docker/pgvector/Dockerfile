# syntax=docker/dockerfile:1
FROM postgres:18-alpine AS build

RUN apk add --no-cache build-base \
    && wget -q -O /tmp/pgvector.tar.gz https://codeload.github.com/pgvector/pgvector/tar.gz/refs/tags/v0.8.2 \
    && echo '69f4019389af05dc1c9548deb8628e62878e6e207c03907f2b8af2016472cdaa  /tmp/pgvector.tar.gz' | sha256sum -c - \
    && tar -xzf /tmp/pgvector.tar.gz -C /tmp \
    && make -C /tmp/pgvector-0.8.2 -j "$(getconf _NPROCESSORS_ONLN)" OPTFLAGS="" with_llvm=no \
    && make -C /tmp/pgvector-0.8.2 with_llvm=no DESTDIR=/out install

FROM postgres:18-alpine
COPY --from=build /out/usr/local/ /usr/local/
