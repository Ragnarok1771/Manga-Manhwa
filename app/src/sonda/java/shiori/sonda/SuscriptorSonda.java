package shiori.sonda;

import rx.Subscriber;

final class SuscriptorSonda extends Subscriber<Integer> {
    int suma;
    boolean terminado;

    @Override
    public void onNext(Integer value) {
        suma += value;
    }

    @Override
    public void onError(Throwable e) {
    }

    @Override
    public void onCompleted() {
        terminado = true;
    }
}
