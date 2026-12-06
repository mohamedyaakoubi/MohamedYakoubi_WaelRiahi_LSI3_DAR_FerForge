# Fairness service image (Python, CORBA over IIOP). Build from the repository root.
#
# Run the tests (this stage has the test packages; the runtime image does not):
#   docker build -f deploy/fairness.Dockerfile --target test -t ferforge-fairness-test .
#   docker run --rm ferforge-fairness-test python -m pytest -q fairness/tests
#
# Build the service image (the last stage, so it is the default target):
#   docker build -f deploy/fairness.Dockerfile -t ferforge-fairness .
#
# Everything the build downloads is pinned (threat model T17): the base image by digest, the two
# omniORB tarballs by SHA-256 (the SHA-1 published on SourceForge is checked too), the Python
# packages by hash (pip --require-hashes). Debian trixie has no python3 package for omniORBpy,
# so both omniORB and omniORBpy are built from source here (ADR 0002).
FROM python:3.14.10-slim-trixie@sha256:f57c4c23b985d95deea5bc5249e2f9c8a512b4cc9d5d3fd31900cbd2f5f0a604 AS base

# ---------------------------------------------------------------------------------------------
# Build stage: compiler, omniORB, omniORBpy, the stubs made from the IDL, the pinned packages.
FROM base AS build

RUN apt-get update \
 && apt-get install -y --no-install-recommends build-essential pkg-config curl bzip2 ca-certificates \
 && rm -rf /var/lib/apt/lists/*

ARG OMNIORB_URL=https://downloads.sourceforge.net/project/omniorb/omniORB/omniORB-4.3.5/omniORB-4.3.5.tar.bz2
ARG OMNIORB_SHA1=340583442068a0ec870958ae1fb55b9e3fa24397
ARG OMNIORB_SHA256=d57c5ec43030b31eeb620b4c8e47d62bf08eab4945dbeab0e094f10c8447bf93
ARG OMNIORBPY_URL=https://downloads.sourceforge.net/project/omniorb/omniORBpy/omniORBpy-4.3.5/omniORBpy-4.3.5.tar.bz2
ARG OMNIORBPY_SHA1=cc0a6f4f63b45c9a683f1e3ffca66ec534e8f339
ARG OMNIORBPY_SHA256=7ad8138c471b45132dc1bcd5b1b429b5fe07eefe9e8579558f1b3606bdda4172

WORKDIR /src
RUN curl -fsSL --retry 3 -o omniORB.tar.bz2 "$OMNIORB_URL" \
 && echo "$OMNIORB_SHA1  omniORB.tar.bz2" | sha1sum -c - \
 && echo "$OMNIORB_SHA256  omniORB.tar.bz2" | sha256sum -c - \
 && curl -fsSL --retry 3 -o omniORBpy.tar.bz2 "$OMNIORBPY_URL" \
 && echo "$OMNIORBPY_SHA1  omniORBpy.tar.bz2" | sha1sum -c - \
 && echo "$OMNIORBPY_SHA256  omniORBpy.tar.bz2" | sha256sum -c - \
 && tar xjf omniORB.tar.bz2 && tar xjf omniORBpy.tar.bz2

# omniORB first, then omniORBpy against it (omniORBpy's README: --with-omniorb).
RUN mkdir /src/omniORB-4.3.5/build && cd /src/omniORB-4.3.5/build \
 && ../configure --prefix=/opt/omni PYTHON=/usr/local/bin/python3 \
 && make -j"$(nproc)" && make install
RUN mkdir /src/omniORBpy-4.3.5/build && cd /src/omniORBpy-4.3.5/build \
 && ../configure --prefix=/opt/omni --with-omniorb=/opt/omni PYTHON=/usr/local/bin/python3 \
 && make -j"$(nproc)" && make install

# Keep only what runs: shared libraries and the Python modules. The compiler, headers and
# omniidl stay in this stage.
RUN set -eux; \
    mkdir /opt/omni-run; \
    cp -a /opt/omni/lib /opt/omni-run/lib; \
    find /opt/omni-run -name '*.a' -delete; \
    find /opt/omni-run -name '*.la' -delete

# Stubs and skeletons from the contract (packages FerForge and FerForge__POA).
COPY idl/FerForge.idl /src/idl/FerForge.idl
RUN mkdir /opt/gen \
 && PYTHONPATH="$(echo /opt/omni/lib/python3*/site-packages)" \
    /opt/omni/bin/omniidl -bpython -C/opt/gen /src/idl/FerForge.idl \
 && test -f /opt/gen/FerForge/__init__.py

# Pinned packages.
COPY fairness/requirements.txt /src/requirements.txt
RUN pip install --no-cache-dir --require-hashes --target /opt/pydeps -r /src/requirements.txt

# ---------------------------------------------------------------------------------------------
# Everything that runs, without the tests' packages.
FROM base AS assembled

COPY --from=build /opt/omni-run/lib /opt/omni/lib
COPY --from=build /opt/gen /opt/gen
COPY --from=build /opt/pydeps /opt/pydeps
COPY fairness/ferforge_fairness /app/fairness/ferforge_fairness

# omniORB's Python modules sit in /opt/omni/lib/python3.14/site-packages, its libraries in /opt/omni/lib.
ENV LD_LIBRARY_PATH=/opt/omni/lib \
    PYTHONPATH=/app/fairness:/opt/gen:/opt/pydeps:/opt/omni/lib/python3.14/site-packages \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1
WORKDIR /app

# ---------------------------------------------------------------------------------------------
# Test target: adds the test packages and the tests. Runs nothing by default.
FROM assembled AS test
COPY fairness/requirements.txt fairness/requirements-test.txt /app/fairness/
RUN pip install --no-cache-dir --require-hashes -r /app/fairness/requirements-test.txt
COPY fairness/tests /app/fairness/tests

# ---------------------------------------------------------------------------------------------
# Runtime image (last stage, so it is the default target).
FROM assembled AS runtime

RUN useradd --system --uid 10002 --no-create-home ferforge-fairness
USER ferforge-fairness

# IIOP port. Reached only from the container network (threat model T55): never published.
ENV FERFORGE_FAIRNESS_PORT=2809
EXPOSE 2809
ENTRYPOINT ["python", "-m", "ferforge_fairness.corba_server"]
