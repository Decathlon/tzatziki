package com.decathlon.tzatziki.spring.jpa.parallel;

import com.decathlon.tzatziki.utils.LaneLocal;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.id.IntegralDataTypeHolder;
import org.hibernate.id.enhanced.AccessCallback;
import org.hibernate.id.enhanced.InitialValueAwareOptimizer;
import org.hibernate.id.enhanced.Optimizer;
import org.hibernate.id.enhanced.PooledOptimizer;
import org.hibernate.sql.ast.tree.expression.Expression;

import java.io.Serializable;

/**
 * Same as the default optimizer, but the ids reserved in the database of a lane are only used by that lane.
 */
public class LanePooledOptimizer implements InitialValueAwareOptimizer, Optimizer {

    private final LaneLocal<PooledOptimizer> optimizers;
    private final int incrementSize;
    private volatile Long initialValue;

    public LanePooledOptimizer(Class<?> returnClass, int incrementSize) {
        this.incrementSize = incrementSize;
        this.optimizers = new LaneLocal<>(() -> {
            PooledOptimizer optimizer = new PooledOptimizer(returnClass, incrementSize);
            if (initialValue != null) {
                optimizer.injectInitialValue(initialValue);
            }
            return optimizer;
        });
    }

    @Override
    public void injectInitialValue(long initialValue) {
        this.initialValue = initialValue;
    }

    @Override
    public Serializable generate(AccessCallback callback) {
        return optimizers.get().generate(callback);
    }

    @Override
    public void reset() {
        optimizers.get().reset();
    }

    @Override
    public IntegralDataTypeHolder getLastSourceValue() {
        return optimizers.get().getLastSourceValue();
    }

    @Override
    public int getIncrementSize() {
        return incrementSize;
    }

    @Override
    public boolean applyIncrementSizeToSourceValues() {
        return true;
    }

    @Override
    public Expression createLowValueExpression(Expression databaseValue, SessionFactoryImplementor sessionFactory) {
        return optimizers.get().createLowValueExpression(databaseValue, sessionFactory);
    }

    @Override
    public int getAdjustment() {
        return optimizers.get().getAdjustment();
    }
}
