package shiori.sonda;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.select.NodeVisitor;

final class VisitanteSonda implements NodeVisitor {
    int elementos;

    @Override
    public void head(Node node, int depth) {
        if (node instanceof Element) elementos++;
    }

    @Override
    public void tail(Node node, int depth) {
    }
}
