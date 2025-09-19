#!/bin/sh

if [ $# -ne 2 ] ; then
    echo "usage $0 <hostname> <port_no>"
    exit 1
fi

javac -cp "lib/gson-2.8.9.jar" -d bin src/*.java src/server/*.java

java -cp "bin:lib/gson-2.8.9.jar" Client $1 $2
