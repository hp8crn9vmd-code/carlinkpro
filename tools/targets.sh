# Sourced by ./project. Commands execute in the disposable build directory.
base=1a763408a612a3facf90648d96fb4f7b771adc43
cache=.deps
artifact=sdk/build/carlinkpro.aar

build_sdk() {
    # Establish engine and package digests from the independent pinned original tree.
    local reference
    reference=$(mktemp -d "$work/reference.XXXXXXXX")
    git -C "$root" archive "$base" | tar -xf - -C "$reference"
    if [[ -d .deps && ! -L .deps ]]; then
        cp -a --reflink=auto .deps "$reference/.deps"
    fi
    (cd "$reference"; ./sdk/build.sh; sha256sum build/carlinkpro.jar build/device.jar sdk/build/carlinkpro.aar > reference.sha256)
    mkdir -p .deps
    cp -a --reflink=auto "$reference/.deps/." .deps/
    cp "$reference/reference.sha256" "$work/reference.sha256"
    ./sdk/build.sh
    sha256sum -c "$work/reference.sha256"
}
unit_tests() { ./build.sh; }
# The original SDK build already invokes the JVM unit suite.
additional_units() { ./android-test.sh; }
integration_tests() {
    ./sdk/receiver.sh
    ./sdk/test.sh
    sha256sum -c "$work/reference.sha256"
}
extended_tests() {
    ./interop.sh
    ./decode.sh
    sha256sum -c "$work/reference.sha256"
}
release_notes() {
    cp upstream.lock sources.lock dependencies dependencies.sha256 "$1/"
}
