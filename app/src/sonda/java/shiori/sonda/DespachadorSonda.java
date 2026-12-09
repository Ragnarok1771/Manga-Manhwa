package shiori.sonda;

import kotlin.coroutines.CoroutineContext;
import kotlinx.coroutines.CoroutineDispatcher;

final class DespachadorSonda extends CoroutineDispatcher {
    @Override
    public void dispatch(CoroutineContext context, Runnable block) {
        block.run();
    }

    @Override
    public boolean isDispatchNeeded(CoroutineContext context) {
        return false;
    }
}
