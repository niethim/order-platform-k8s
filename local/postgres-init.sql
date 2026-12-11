CREATE ROLE order_svc WITH LOGIN PASSWORD 'order_svc';
CREATE DATABASE orders_db OWNER order_svc;

CREATE ROLE inventory_svc WITH LOGIN PASSWORD 'inventory_svc';
CREATE DATABASE inventory_db OWNER inventory_svc;
