-- ids reserved by blocks by Hibernate
create sequence orders_seq increment by 50;
create table orders
(
    id    BIGINT PRIMARY KEY,
    buyer VARCHAR(255) NOT NULL,
    price INT          NOT NULL
);
