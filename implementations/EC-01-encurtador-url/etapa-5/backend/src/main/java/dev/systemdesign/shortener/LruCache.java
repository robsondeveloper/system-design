package dev.systemdesign.shortener;

import java.util.HashMap;
import java.util.Map;

/**
 * Cache LRU em memória, com capacidade fixa: quando enche, sai o item usado há mais tempo.
 *
 * <p>É a camada local da Etapa 3, para a hot key extrema: o link viral é servido da memória do
 * app, sem ida ao Redis. A estrutura é a clássica: um {@link HashMap} acha o nó em O(1) e uma
 * lista duplamente ligada guarda a ordem de uso, do mais recente (logo depois de {@code head}) ao
 * mais antigo (logo antes de {@code tail}). Ler um item o move para a frente; inserir além da
 * capacidade remove o de trás.
 *
 * <p>{@code new LinkedHashMap<>(16, 0.75f, true)} com {@code removeEldestEntry} faz o mesmo em
 * cinco linhas. A estrutura fica à mostra aqui porque o LRU é um dos conceitos do EC.
 *
 * <p><b>Toda leitura é uma escrita.</b> Num LRU, um acerto muda a ordem da lista, então até o
 * {@code get} precisa do lock. Com um link viral, todas as threads disputam o mesmo lock. Aqui
 * isso custa pouco (a seção crítica tem meia dúzia de ponteiros), mas é por isso que caches de
 * produção, como o Caffeine, registram os acessos num buffer e reordenam a lista depois.
 */
final class LruCache<K, V> {

    private static final class Node<K, V> {
        K key;
        V value;
        Node<K, V> prev;
        Node<K, V> next;
    }

    private final int capacity;
    private final Map<K, Node<K, V>> index;
    // Sentinelas: a lista nunca fica vazia, e inserir ou remover não precisa testar null.
    private final Node<K, V> head = new Node<>();
    private final Node<K, V> tail = new Node<>();
    private long evictions;

    LruCache(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("a capacidade do LRU deve ser ao menos 1: " + capacity);
        }
        this.capacity = capacity;
        this.index = HashMap.newHashMap(capacity + 1);
        head.next = tail;
        tail.prev = head;
    }

    /** Devolve o valor, ou {@code null}, e marca o item como o mais recente. */
    synchronized V get(K key) {
        Node<K, V> node = index.get(key);
        if (node == null) {
            return null;
        }
        unlink(node);
        linkAtFront(node);
        return node.value;
    }

    synchronized void put(K key, V value) {
        Node<K, V> node = index.get(key);
        if (node != null) {
            node.value = value;
            unlink(node);
            linkAtFront(node);
            return;
        }
        node = new Node<>();
        node.key = key;
        node.value = value;
        index.put(key, node);
        linkAtFront(node);
        if (index.size() > capacity) {
            Node<K, V> eldest = tail.prev;
            unlink(eldest);
            index.remove(eldest.key);
            evictions++;
        }
    }

    /**
     * Apaga o item, se existir (Etapa 5: um link desativado sai do LRU de todas as instâncias).
     * Devolve se havia algo para apagar.
     */
    synchronized boolean remove(K key) {
        Node<K, V> node = index.remove(key);
        if (node == null) {
            return false;
        }
        unlink(node);
        return true;
    }

    synchronized int size() {
        return index.size();
    }

    synchronized long evictions() {
        return evictions;
    }

    int capacity() {
        return capacity;
    }

    private void unlink(Node<K, V> node) {
        node.prev.next = node.next;
        node.next.prev = node.prev;
    }

    private void linkAtFront(Node<K, V> node) {
        node.prev = head;
        node.next = head.next;
        head.next.prev = node;
        head.next = node;
    }
}
