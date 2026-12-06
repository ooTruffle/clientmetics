package org.polyfrost.polyplus.client.cosmetics.capes;

import kotlin.coroutines.Continuation;

/** Compile-only stub of PolyPlus 2.6's type; the real one is used at runtime. */
public interface CapeSource {
    CapeProvider getProvider();

    CapeTier getTier();

    String getId();

    String getName();

    String getEditUrl();

    String getEditLabel();

    /** Kotlin {@code suspend fun openEditor(): String?}. */
    Object openEditor(Continuation<? super String> completion);

    boolean available();

    CapeLook capeFor(CapeTarget target);
}
