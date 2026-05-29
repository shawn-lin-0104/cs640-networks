# List the class files we want to end up with
CLASSES = src/TCPend.class src/Segment.class

# The default 'make' target
all: $(CLASSES)

# This rule says: if either .java file changes, run javac on BOTH
$(CLASSES): src/TCPend.java src/Segment.java
	javac src/TCPend.java src/Segment.java

clean:
	rm -f src/*.class
