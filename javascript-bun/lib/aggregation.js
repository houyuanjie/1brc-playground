function Aggregation() {
    return {
        min: Infinity,
        max: -Infinity,
        sum: 0,
        count: 0,

        update(value) {
            if (value < this.min) this.min = value;
            if (this.max < value) this.max = value;
            this.sum += value;
            this.count += 1;
        },

        merge(other) {
            if (other.min < this.min) this.min = other.min;
            if (this.max < other.max) this.max = other.max;
            this.sum += other.sum;
            this.count += other.count;
        },

        getMean() {
            return this.sum / this.count;
        },
    };
}

export default Aggregation;
