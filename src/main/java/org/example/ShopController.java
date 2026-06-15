package org.example;

import jakarta.persistence.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@RestController
public class ShopController {

    // ── Entities ──────────────────────────────────────────────────────────────

    @Entity
    @Table(name = "customers")
    public static class Customer {
        @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
        public String name;
        public int loyaltyPoints;
    }

    @Entity
    @Table(name = "products")
    public static class Product {
        @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
        public String name;
        public double price;
        public int stock;
        public String tags;
    }

    @Entity
    @Table(name = "orders")
    public static class OrderHeader {
        @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
        public Long customerId;
        public String status;
        public double total;

        @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
        @JoinColumn(name = "order_id")
        public List<OrderLine> lines = new ArrayList<>();
    }

    @Entity
    @Table(name = "order_lines")
    public static class OrderLine {
        @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
        public Long productId;
        public int quantity;
        public double linePrice;
    }

    public static class CustomerSpend {
        public Long customerId;
        public String name;
        public double totalSpend;
        public CustomerSpend(Long customerId, String name, double totalSpend) {
            this.customerId  = customerId;
            this.name        = name;
            this.totalSpend  = totalSpend;
        }
    }

    @PersistenceContext
    private EntityManager entityManager;

    // ── Customers ────────────────────────────────────────────────────────────

    @GetMapping("/customers/{id}")
    public Customer getCustomer(@PathVariable Long id) {
        Customer c = entityManager.find(Customer.class, id);
        if (c == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return c;
    }

    @PostMapping("/customers")
    @Transactional
    public Customer createCustomer(@RequestBody Customer customer) {
        customer.id = null;
        customer.loyaltyPoints = 0;
        entityManager.persist(customer);
        return customer;
    }

    @GetMapping("/customers/{id}/ordered-products")
    public List<String> productsOrderedByCustomer(@PathVariable Long id) {
        if (entityManager.find(Customer.class, id) == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);

        List<OrderHeader> allOrders = entityManager.createQuery(
                "SELECT o FROM OrderHeader o", OrderHeader.class).getResultList();

        List<String> productNames = new ArrayList<>();

        for (OrderHeader order : allOrders) {
            if (!order.customerId.equals(id)) continue;

            for (OrderLine line : order.lines) {
                Product product = entityManager.find(Product.class, line.productId);

                if (product != null && !productNames.contains(product.name)) {
                    productNames.add(product.name);
                }
            }
        }
        return productNames;
    }

    // ── Products ─────────────────────────────────────────────────────────────

    @GetMapping("/products/{id}")
    public Product getProduct(@PathVariable Long id) {
        Product p = entityManager.find(Product.class, id);
        if (p == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return p;
    }

    @PostMapping("/products")
    @Transactional
    public Product createProduct(@RequestBody Product product) {
        product.id = null;
        entityManager.persist(product);
        return product;
    }


    // ── Orders ────────────────────────────────────────────────────────────────

    @GetMapping("/orders/{id}")
    public OrderHeader getOrder(@PathVariable Long id) {
        OrderHeader o = entityManager.find(OrderHeader.class, id);
        if (o == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return o;
    }

    @PostMapping("/orders")
    @Transactional
    public OrderHeader placeOrder(@RequestBody OrderHeader order) {
        if (entityManager.find(Customer.class, order.customerId) == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "customer not found");
        if (order.lines == null || order.lines.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "order has no lines");

        double subtotal = 0;
        for (OrderLine line : order.lines) {
            Product product = entityManager.find(Product.class, line.productId);
            if (product == null)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "product not found");
            if (line.quantity <= 0)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "quantity must be positive");
            if (product.stock < line.quantity)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "insufficient stock");

            double linePrice = product.price * line.quantity;
            if (line.quantity >= 10) linePrice *= 0.9;
            line.linePrice = linePrice;
            subtotal += linePrice;
            product.stock -= line.quantity;
        }

        order.id     = null;
        order.status = "NEW";
        order.total  = subtotal >= 500 ? subtotal * 0.95 : subtotal;
        entityManager.persist(order);
        return order;
    }

    @GetMapping("/orders/search")
    public List<OrderHeader> searchOrdersByProductName(@RequestParam String productName) {
        List<OrderHeader> allOrders = entityManager.createQuery(
                "SELECT o FROM OrderHeader o", OrderHeader.class).getResultList();

        List<OrderHeader> matched = new ArrayList<>();
        for (OrderHeader order : allOrders) {
            for (OrderLine line : order.lines) {
                Product product = entityManager.find(Product.class, line.productId);

                if (product != null && product.name.toLowerCase().contains(productName.toLowerCase())) {
                    matched.add(order);
                    break;
                }
            }
        }
        return matched;
    }

    // ── Reporting ─────────────────────────────────────────────────────────────

    @GetMapping("/reports/top-customers")
    public List<CustomerSpend> topCustomers(@RequestParam(defaultValue = "10") int n) {
        List<Customer> allCustomers = entityManager.createQuery("SELECT c FROM Customer c", Customer.class)
                .getResultList();
        List<OrderHeader> allOrders = entityManager.createQuery("SELECT o FROM OrderHeader o", OrderHeader.class)
                .getResultList();

        Map<Long, Double> spendByCustomer = new HashMap<>();

        for (Customer customer : allCustomers) {
            double total = 0;
            for (OrderHeader order : allOrders) {
                if (order.customerId.equals(customer.id) && (order.status.equals("PAID") || order.status.equals("SHIPPED"))) {
                    total += order.total;
                }
            }
            spendByCustomer.put(customer.id, total);
        }

        List<CustomerSpend> result = new ArrayList<>();
        for (Customer customer : allCustomers) {
            result.add(new CustomerSpend(customer.id, customer.name, spendByCustomer.get(customer.id)));
        }

        result.sort((a, b) -> Double.compare(b.totalSpend, a.totalSpend));

        if (result.size() > n) {
            result = result.subList(0, n);
        }

        return result;
    }

    @GetMapping("/reports/low-stock")
    public List<Product> lowStockProducts(@RequestParam List<String> tags,
                                          @RequestParam(defaultValue = "10") int threshold) {
        List<Product> allProducts = entityManager.createQuery("SELECT p FROM Product p", Product.class)
                .getResultList();

        List<Product> result = new ArrayList<>();
        for (Product product : allProducts) {
            if (product.stock <= threshold && hasAnyTag(product, tags)) {
                result.add(product);
            }
        }
        return result;
    }

    private boolean hasAnyTag(Product product, List<String> requestedTags) {
        if (product.tags == null || product.tags.isBlank()) return false;
        String[] productTags = product.tags.split(",");
        for (String requested : requestedTags) {
            for (String productTag : productTags) {
                if (productTag.trim().equalsIgnoreCase(requested.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

}
