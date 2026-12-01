package jaliwebengine.JaliDB.Instructions;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Runs the instruction optimizer in a dedicated background thread.
 *
 * The service continuously distributes pending instructions
 * from the main queue to available worker queues.
 */
public final class InstructionOptimizerService
        implements Runnable, AutoCloseable {

    private static final long MINIMUM_IDLE_WAIT_MILLIS = 1L;
    private static final long MAXIMUM_FAILURE_BACKOFF_MILLIS = 5000L;

    private final InstructionOptimizer optimizer;
    private final long idleWaitMillis;

    private volatile boolean running;
    private volatile Exception lastFailure;

    private Thread optimizerThread;


    public InstructionOptimizerService(
            InstructionOptimizer optimizer,
            long idleWaitMillis
    ) {

        this.optimizer = Objects.requireNonNull(
                optimizer,
                "Instruction optimizer cannot be null."
        );

        if (idleWaitMillis < 0) {
            throw new IllegalArgumentException(
                    "Idle wait time cannot be negative."
            );
        }

        this.idleWaitMillis = idleWaitMillis;
        this.running = false;
        this.lastFailure = null;
    }


    /**
     * Starts the optimizer service.
     *
     * Calling start while the service is already running
     * has no effect.
     */
    public synchronized void start() {

        if (optimizerThread != null
                && optimizerThread.isAlive()) {
            return;
        }

        running = true;
        lastFailure = null;

        Thread newThread = new Thread(
                this,
                "JaliDB-Instruction-Optimizer"
        );

        newThread.setDaemon(false);

        optimizerThread = newThread;

        try {

            newThread.start();

        } catch (RuntimeException exception) {

            running = false;
            optimizerThread = null;

            throw exception;
        }
    }


    /**
    * Requests the optimizer service to stop gracefully.
    *
    * The current optimization cycle is allowed to finish.
    * If the optimizer is sleeping, it is awakened without
    * interrupting any active persistence operation.
    *
    * This method does not wait for termination.
    * Use awaitTermination when waiting is required.
    */
   public synchronized void stop() {

       running = false;

       if (optimizerThread != null) {
           LockSupport.unpark(optimizerThread);
       }
   }


    /**
     * Main optimizer loop.
     */
    @Override
    public void run() {

        Thread currentThread = Thread.currentThread();

        int consecutiveFailures = 0;

        try {

            while (running) {

                long waitMillis = 0L;

                try {

                    int distributed =
                            optimizer.optimizeOnce();

                    consecutiveFailures = 0;
                    lastFailure = null;

                    /*
                     * If no instructions were distributed,
                     * wait before checking again.
                     *
                     * If work was distributed, immediately
                     * attempt to process the next batch.
                     */
                    if (distributed == 0) {

                        waitMillis = Math.max(
                                idleWaitMillis,
                                MINIMUM_IDLE_WAIT_MILLIS
                        );
                    }

                } catch (Exception exception) {

                    lastFailure = exception;

                    consecutiveFailures++;

                    waitMillis = calculateFailureBackoff(
                            consecutiveFailures
                    );
                }

                if (!running) {
                    break;
                }

                if (waitMillis > 0 && running) {

                    LockSupport.parkNanos(
                            TimeUnit.MILLISECONDS.toNanos(waitMillis)
                    );
                }
            }

        } finally {

            synchronized (this) {

                /*
                 * Do not allow an old optimizer thread to
                 * overwrite the state of a newer thread.
                 */
                if (optimizerThread == currentThread) {
                    running = false;
                }
            }
        }
    }


    /**
     * Calculates an exponentially increasing retry delay.
     *
     * The delay is capped to prevent excessively long recovery
     * periods while avoiding a rapid failure loop.
     */
    private long calculateFailureBackoff(int consecutiveFailures) {

        if (idleWaitMillis > 0) {
            return Math.min(
                    MAXIMUM_FAILURE_BACKOFF_MILLIS,
                    Math.max(
                            idleWaitMillis,
                            calculateExponentialBackoff(
                                    consecutiveFailures
                            )
                    )
            );
        }

        return calculateExponentialBackoff(
                consecutiveFailures
        );
    }


    private long calculateExponentialBackoff(
            int consecutiveFailures
    ) {

        long delay = MINIMUM_IDLE_WAIT_MILLIS;

        for (int i = 1; i < consecutiveFailures; i++) {

            if (delay >= MAXIMUM_FAILURE_BACKOFF_MILLIS / 2) {
                return MAXIMUM_FAILURE_BACKOFF_MILLIS;
            }

            delay *= 2;
        }

        return Math.min(
                delay,
                MAXIMUM_FAILURE_BACKOFF_MILLIS
        );
    }


    /**
    * Waits for the optimizer thread to terminate.
    *
    * A timeout of zero performs an immediate termination check.
    *
    * The service monitor is released before joining the thread
    * so the optimizer can acquire the monitor in its finally block.
    *
    * @return true if the thread terminated, false if it is
    *         still running after the timeout.
    */
   public boolean awaitTermination(
           long timeoutMillis
   ) throws InterruptedException {

       if (timeoutMillis < 0) {
           throw new IllegalArgumentException(
                   "Timeout cannot be negative."
           );
       }

       /*
        * Safely obtain the current optimizer thread.
        *
        * Do not hold this monitor while waiting for termination.
        */
       Thread thread;

       synchronized (this) {
           thread = optimizerThread;
       }

       if (thread == null || !thread.isAlive()) {
           return true;
       }

       if (thread == Thread.currentThread()) {
           throw new IllegalStateException(
                   "Optimizer thread cannot wait for its own termination."
           );
       }

       if (timeoutMillis == 0) {
           return !thread.isAlive();
       }

       long timeoutNanos =
               TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

       long deadline =
               System.nanoTime() + timeoutNanos;

       while (thread.isAlive()) {

           long remainingNanos =
                   deadline - System.nanoTime();

           if (remainingNanos <= 0) {
               return false;
           }

           long remainingMillis =
                   TimeUnit.NANOSECONDS.toMillis(
                           remainingNanos
                   );

           int remainingNanosPart =
                   (int) (
                           remainingNanos
                                   - TimeUnit.MILLISECONDS.toNanos(
                                           remainingMillis
                                   )
                   );

           thread.join(
                   remainingMillis,
                   remainingNanosPart
           );
       }

       return true;
   }


    /**
     * Stops the service and waits for termination.
     *
     * @return true if the optimizer terminated within the timeout.
     */
    public boolean shutdown(long timeoutMillis)
            throws InterruptedException {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }

        stop();

        return awaitTermination(timeoutMillis);
    }


    public boolean isRunning() {
        return running;
    }


    public synchronized boolean isAlive() {
        return optimizerThread != null
                && optimizerThread.isAlive();
    }


    public Exception getLastFailure() {
        return lastFailure;
    }


    public long getIdleWaitMillis() {
        return idleWaitMillis;
    }


    public InstructionOptimizer getOptimizer() {
        return optimizer;
    }


    @Override
    public void close() {
        stop();
    }
}