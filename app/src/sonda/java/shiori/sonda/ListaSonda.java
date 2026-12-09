package shiori.sonda;

final class ListaSonda extends kotlin.collections.AbstractList<String> {
    private final String[] datos = {"a", "b", "c"};

    @Override
    public String get(int index) {
        return datos[index];
    }

    @Override
    public int getSize() {
        return datos.length;
    }
}
